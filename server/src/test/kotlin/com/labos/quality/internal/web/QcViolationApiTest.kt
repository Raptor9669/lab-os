package com.labos.quality.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.astm.ResultLine
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.QcReading
import com.labos.test.TestDatabase
import com.labos.test.TestDevices
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestQuality
import com.labos.test.TestQuality.Companion.VIOLATIONS
import com.labos.test.TestResults
import com.labos.test.TestTenant
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** What follows a QC failure (ADR-126): the corrective action, where the rules count from, and the results at risk. */
@IntegrationTest
internal class QcViolationApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val quality: TestQuality,
    ) {
        @Test
        @Verifies("REQ-QUAL-015")
        fun `rules that look at earlier runs start afresh only from a corrective action that says so`() {
            val lab = setUp()
            val start = Instant.now().minus(2, ChronoUnit.HOURS)
            // Each is 1.5 SD above the mean: four in a row fail 4-1s.
            repeat(3) { run(lab, SHIFTED, start.plusSeconds(it * 60L)) shouldBe "accepted" }
            run(lab, SHIFTED, start.plusSeconds(240)) shouldBe "rejected"
            val first = openViolation(lab)

            quality.recordAction(lab.bench, first, countsAfresh = false).andExpect { status { isForbidden() } }
            quality.recordAction(lab.signatory, first, countsAfresh = false, version = 2).andExpect { status { isPreconditionFailed() } }
            quality.recordAction(lab.signatory, first, countsAfresh = false).andExpect {
                status { isOk() }
                jsonPath("$.correctiveAction") { value(TestQuality.CORRECTIVE_ACTION) }
                jsonPath("$.countsAfresh") { value(false) }
                jsonPath("$.resolvedAt") { doesNotExist() }
            }
            quality.recordAction(lab.signatory, first, countsAfresh = true, version = 2).andExpect {
                jsonPath("$.code") { value("QUALITY_ACTION_RECORDED") }
            }
            // Running the control again passes no shift that is still there.
            run(lab, SHIFTED, start.plusSeconds(300)) shouldBe "rejected"

            val second = openViolation(lab, index = 1)
            quality.recordAction(lab.signatory, second, countsAfresh = true).andExpect { status { isOk() } }
            run(lab, SHIFTED, Instant.now()) shouldBe "accepted"

            for (violation in listOf(first, second)) {
                quality.resolve(lab.signatory, violation, version = 2).andExpect { jsonPath("$.code") { value("QUALITY_ACTION_RECORDED") } }
                quality.resolve(lab.signatory, violation, version = 2, correctiveAction = null).andExpect { status { isOk() } }
            }
            labs.audited(lab.tenant, "quality") shouldContainAll
                listOf("quality.qc-violation.action-recorded", "quality.qc-violation.resolved")
        }

        @Test
        @Verifies("REQ-QUAL-016")
        fun `the results measured since the last good run are listed, and a validated one is reviewed before the violation is resolved`() {
            val lab = setUp()
            val now = Instant.now()
            measure(lab, now.minus(3, ChronoUnit.HOURS))
            run(lab, "10.0", now.minus(2, ChronoUnit.HOURS)) shouldBe "accepted"
            val released = measure(lab, now.minus(1, ChronoUnit.HOURS))
            results.enter(lab.bench, released.id, "TLC", version = 2, value = "7.2").andExpect { status { isOk() } }
            results.validate(lab.bench, released.id, version = 3).andExpect { status { isOk() } }
            run(lab, "10.8", now.minus(30, ChronoUnit.MINUTES)) shouldBe "rejected"
            val held = measure(lab, now.minus(20, ChronoUnit.MINUTES))
            val violation = openViolation(lab)

            mvc.get("$VIOLATIONS/$violation/results-at-risk") { with(lab.bench) }.andExpect {
                status { isOk() }
                jsonPath("$.lastGoodRunAt") { exists() }
                jsonPath("$.until") { doesNotExist() }
                jsonPath("$.more") { value(false) }
                jsonPath("$.items[*].sampleId") { value(contains(released.sampleId, held.sampleId)) }
                jsonPath("$.items[0].parameterCodes") { value(contains("HB")) }
                jsonPath("$.items[0].validatedAt") { exists() }
                jsonPath("$.items[1].validatedAt") { doesNotExist() }
            }
            mvc.get("$VIOLATIONS/$violation/results-at-risk") { with(labs.staff(lab.tenant, StandardRole.FRONT_DESK)) }.andExpect {
                status { isForbidden() }
            }

            run(lab, "10.0", now.minus(10, ChronoUnit.MINUTES)) shouldBe "accepted"
            quality.resolve(lab.signatory, violation).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("QUALITY_RESOLUTION_INVALID") }
                jsonPath("$.errors[0].field") { value("resultsReview") }
            }
            quality.resolve(lab.signatory, violation, resultsReview = "Measured again: within 0.1 g/dL").andExpect {
                status { isOk() }
                jsonPath("$.resultsReview") { value("Measured again: within 0.1 g/dL") }
            }
            mvc.get("$VIOLATIONS/$violation/results-at-risk") { with(lab.bench) }.andExpect {
                jsonPath("$.until") { exists() }
                jsonPath("$.items.length()") { value(2) }
            }
        }

        /** Records a run of haemoglobin's one level and says what the rules made of it. */
        private fun run(
            lab: Lab,
            value: String,
            at: Instant,
        ): String {
            val run = quality.run(lab.bench, lab.analyzer, lab.cbc, QcReading(lab.material, "HB", value), runAt = at)
            return JsonPath.read(run.andExpect { status { isCreated() } }.andReturn().response.contentAsString, "$.status")
        }

        private fun openViolation(
            lab: Lab,
            index: Int = 0,
        ): UUID {
            val open = mvc.get(VIOLATIONS) { with(lab.bench) }.andReturn().response.contentAsString
            return UUID.fromString(JsonPath.read(open, "$.items[$index].id"))
        }

        /** A sample whose haemoglobin the analyzer sent at [at]. */
        private fun measure(
            lab: Lab,
            at: Instant,
        ): Measured {
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val id = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            instruments.awaitAccepted(tube)
            val line = ResultLine(1, tube.sampleId, "HGB", "13.2", "g/dL", "", "N", "F", "20261216093000", "", false)
            instruments.receive(lab.tenant, lab.device, lab.analyzer, at, line)
            results.awaitDetails(lab.bench, id) { "13.2" in it }
            return Measured(id, tube.sampleId)
        }

        private fun setUp(): Lab {
            val lab = results.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val device = devices.agent(lab.tenant, admin).deviceId
            val analyzer = instruments.analyzer(admin, device)
            instruments.approvedMapping(admin, signatory, analyzer, "HGB", lab.cbc, parameter = "HB")
            instruments.approveInterface(signatory, analyzer)
            // The interface went live before the values these tests send from earlier today.
            TestDatabase.executeAsOwner(
                "update instruments.analyzer set live_since = live_since - interval '1 day' where id = '$analyzer'",
            )
            val material = quality.material(signatory, 1)
            quality.target(signatory, analyzer, lab.cbc, material, mean = "10.0", sd = "0.2").andExpect { status { isCreated() } }
            return Lab(lab.tenant, device, analyzer, lab.cbc, material, lab.bench, signatory)
        }

        private data class Measured(
            val id: UUID,
            val sampleId: String,
        )

        private data class Lab(
            val tenant: TestTenant,
            val device: UUID,
            val analyzer: UUID,
            val cbc: UUID,
            val material: UUID,
            val bench: RequestPostProcessor,
            val signatory: RequestPostProcessor,
        )

        private companion object {
            /** Haemoglobin 1.5 SD above its target's mean. */
            const val SHIFTED = "10.3"
        }
    }
