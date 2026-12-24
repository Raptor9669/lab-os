package com.labos.specimen.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.catalog.TestId
import com.labos.catalog.Tests
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.specimen.events.SpecimenAccepted
import com.labos.specimen.events.SpecimenCollected
import com.labos.specimen.events.SpecimenReceived
import com.labos.specimen.events.SpecimenSent
import com.labos.specimen.internal.domain.SampleId
import com.labos.test.IntegrationTest
import com.labos.test.PricedLab
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.sql.SQLException
import java.util.UUID

/** A visit's samples, their sample IDs and the steps each one goes through (ADR-041). */
@IntegrationTest
@RecordApplicationEvents
internal class SpecimenApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val tests: Tests,
        private val json: JsonMapper,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-SPEC-001", "REQ-SPEC-002")
        fun `the desk makes a visit's labels once, a tube for each tube type in the order of draw`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val glucose = labs.pricedTest(lab.tenant, "GLU", PRICE, tube = "fluoride")
            val liver = labs.pricedTest(lab.tenant, "LFT", PRICE, tube = "serum")
            val clotting = labs.pricedTest(lab.tenant, "PT", PRICE, tube = "citrate")
            val urine = labs.pricedTest(lab.tenant, "URN", PRICE, tube = "urine")
            val semen = labs.pricedTest(lab.tenant, "SEM", PRICE, tube = "other")
            val culture = labs.pricedTest(lab.tenant, "CUL", PRICE, tube = "other")
            val patient = labs.patient(desk)
            val visit = labs.visit(desk, patient, lab.tenant.siteId, lab.cbc, glucose, semen, liver, lab.abo, urine, clotting, culture)
            val key = UUID.randomUUID()

            makeLabels(desk, visit, key).andExpect {
                status { isCreated() }
                jsonPath("$.items[*].tube") { value(contains("citrate", "serum", "edta", "fluoride", "urine", "other", "other")) }
                jsonPath("$.items[*].sampleId") { value(contains(*(1..7).map { SampleId.of(it).value }.toTypedArray())) }
                jsonPath("$.items[*].status") { value(contains(*Array(7) { "labelled" })) }
                jsonPath("$.items[0].tests[*].code") { value(contains("PT")) }
                jsonPath("$.items[2].tests[*].code") { value(contains("CBC", "ABO")) }
                jsonPath("$.items[5].tests[*].code") { value(contains("SEM")) }
                jsonPath("$.items[6].tests[*].code") { value(contains("CUL")) }
                jsonPath("$.items[0].visit.id") { value(visit.toString()) }
                jsonPath("$.items[0].patient.id") { value(patient.toString()) }
                jsonPath("$.items[0].patient.fullName") { value("Test Patient") }
                jsonPath("$.items[0].patient.sex") { value("female") }
                jsonPath("$.items[0].patient.birthDateApproximate") { value(true) }
                jsonPath("$.items[0].labelled.by") { exists() }
                jsonPath("$.items[0].collected") { doesNotExist() }
            }
            makeLabels(desk, visit, key).andExpect { jsonPath("$.items[0].sampleId") { value(SampleId.of(1).value) } }
            makeLabels(desk, visit).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("SPECIMEN_VISIT_LABELLED") }
            }

            mvc.get("$SPECIMENS?visitId=$visit") { with(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].tube") { value(contains("citrate", "serum", "edta", "fluoride", "urine", "other", "other")) }
            }
            labs.audited(lab.tenant, "specimen") shouldContainExactly List(7) { "specimen.sample.labelled" }
        }

        @Test
        @Verifies("REQ-SPEC-020", "REQ-CATL-018")
        fun `fasting and after-meal tests of one tube type are two samples, each with its own label and collection time`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val afterMeal =
                labs.pricedTest(
                    lab.tenant,
                    "PPBS",
                    PRICE,
                    tube = "fluoride",
                    timing = mapOf("moment" to "after-meal", "minutesAfter" to 120),
                )
            val fasting = labs.pricedTest(lab.tenant, "FBS", PRICE, tube = "fluoride", timing = mapOf("moment" to "fasting"))
            val anyTime = labs.pricedTest(lab.tenant, "GLY", PRICE, tube = "fluoride")
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, afterMeal, anyTime, fasting)

            val made =
                makeLabels(desk, visit)
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.items.length()") { value(2) }
                        jsonPath("$.items[0].timing.moment") { value("fasting") }
                        jsonPath("$.items[0].timing.minutesAfter") { doesNotExist() }
                        jsonPath("$.items[0].tests[*].code") { value(contains("GLY", "FBS")) }
                        jsonPath("$.items[1].timing.moment") { value("after-meal") }
                        jsonPath("$.items[1].timing.minutesAfter") { value(120) }
                        jsonPath("$.items[1].tests[*].code") { value(contains("PPBS")) }
                    }.andReturn()
                    .response.contentAsString
            val first = JsonPath.read<String>(made, "$.items[0].id")
            mvc
                .put("$SPECIMENS/$first/collection") {
                    with(desk)
                    with(csrfToken())
                }.andExpect { status { isOk() } }
            mvc.get("$SPECIMENS?visitId=$visit") { with(desk) }.andExpect {
                jsonPath("$.items[*].status") { value(contains("collected", "labelled")) }
            }
        }

        @Test
        @Verifies("REQ-SPEC-001")
        fun `each site draws sample IDs from blocks of its own, which never overlap or repeat`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val glucose = labs.pricedTest(lab.tenant, "GLU", PRICE, tube = "fluoride")
            val patient = labs.patient(desk)
            val kothrud = labs.addSite(lab.tenant, "KOTH")
            makeLabels(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc)).andExpect {
                jsonPath("$.items[*].sampleId") { value(contains(SampleId.of(1).value)) }
            }
            makeLabels(desk, labs.visit(desk, patient, kothrud, lab.cbc)).andExpect {
                jsonPath("$.items[*].sampleId") { value(contains(SampleId.of(BLOCK + 1).value)) }
            }

            TestDatabase.executeAsOwner(
                """
                update specimen.sample_id_block set last_drawn = last_value - 1
                where tenant_id = '${lab.tenant.tenantId}' and site_id = '${lab.tenant.siteId}'
                """.trimIndent(),
            )
            makeLabels(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc, glucose)).andExpect {
                jsonPath("$.items[*].sampleId") { value(contains(SampleId.of(BLOCK).value, SampleId.of(2 * BLOCK + 1).value)) }
            }
            shouldThrow<SQLException> {
                TestDatabase.executeAsOwner(
                    """
                    insert into specimen.specimen
                      (id, tenant_id, site_id, sample_id, visit_id, position, tube, status, labelled_at, entry_mode)
                    select gen_random_uuid(), tenant_id, site_id, sample_id, gen_random_uuid(), 1, tube, status, labelled_at, entry_mode
                    from specimen.specimen where tenant_id = '${lab.tenant.tenantId}' limit 1
                    """.trimIndent(),
                )
            }.sqlState shouldBe UNIQUE_VIOLATION
        }

        @Test
        @Verifies("REQ-SPEC-003")
        fun `samples are collected, received and accepted in order and once, and acceptance moves their tests on`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val phlebotomist = labs.staff(lab.tenant, StandardRole.PHLEBOTOMIST)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val glucose = labs.pricedTest(lab.tenant, "GLU", PRICE, tube = "fluoride")
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, glucose)
            val (edta, fluoride) = makeLabels(desk, visit).ids()

            step(bench, edta, "receipt").andExpect { refused("SPECIMEN_NOT_COLLECTED") }
            step(bench, edta, "acceptance").andExpect { refused("SPECIMEN_NOT_RECEIVED") }
            step(bench, edta, "collection").andExpect { status { isForbidden() } }
            val collectedAt =
                step(phlebotomist, edta, "collection")
                    .andExpect {
                        status { isOk() }
                        jsonPath("$.status") { value("collected") }
                        jsonPath("$.collected.by") { exists() }
                    }.read("$.collected.at")
            step(phlebotomist, edta, "collection").andExpect { jsonPath("$.collected.at") { value(collectedAt) } }
            step(phlebotomist, edta, "receipt").andExpect { status { isForbidden() } }
            step(bench, edta, "receipt").andExpect { jsonPath("$.status") { value("received") } }
            step(bench, edta, "acceptance").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("accepted") }
                jsonPath("$.received.at") { exists() }
                jsonPath("$.accepted.by") { exists() }
            }
            step(bench, edta, "acceptance").andExpect { jsonPath("$.status") { value("accepted") } }
            step(phlebotomist, edta, "collection").andExpect { jsonPath("$.status") { value("accepted") } }

            mvc.get("/api/v1/orders/visits/$visit") { with(desk) }.andExpect {
                jsonPath("$.items[*].testCode") { value(contains("CBC", "GLU")) }
                jsonPath("$.items[*].status") { value(contains("in_process", "ordered")) }
            }
            mvc.get("$SPECIMENS/$fluoride") { with(bench) }.andExpect { jsonPath("$.status") { value("labelled") } }
            labs.audited(lab.tenant, "specimen") shouldContainExactly
                listOf(
                    "specimen.sample.labelled",
                    "specimen.sample.labelled",
                    "specimen.sample.collected",
                    "specimen.sample.received",
                    "specimen.sample.accepted",
                )
            val ofLab = { event: com.labos.platform.TenantEvent -> event.tenantId == lab.tenant.tenantId }
            events.stream(SpecimenCollected::class.java).filter(ofLab).map { it.specimenId.value }.toList() shouldContainExactly
                listOf(edta)
            events.stream(SpecimenReceived::class.java).filter(ofLab).map { it.specimenId.value }.toList() shouldContainExactly listOf(edta)
            val accepted = events.stream(SpecimenAccepted::class.java).filter(ofLab).toList().single()
            accepted.sampleId shouldBe SampleId.of(1).value
            val cbcVersion = lab.tenant.asSystem { tests.orderable(listOf(TestId(lab.cbc))) }.getValue(TestId(lab.cbc)).versionId
            accepted.items.single().testVersionId shouldBe cbcVersion
        }

        @Test
        @Verifies("REQ-SPEC-003")
        fun `the database refuses to change a recorded step, or to delete a sample`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val sample = makeLabels(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)).ids().single()
            step(desk, sample, "collection").andExpect { status { isOk() } }

            shouldThrow<SQLException> {
                TestDatabase.executeAsOwner(
                    "update specimen.specimen set collected_at = collected_at + interval '1 hour' where id = '$sample'",
                )
            }.sqlState shouldBe CHECK_VIOLATION
            shouldThrow<SQLException> {
                TestDatabase.executeAsOwner("update specimen.specimen set collected_by = null where id = '$sample'")
            }.sqlState shouldBe CHECK_VIOLATION
            listOf(
                "update specimen.specimen set labelled_at = now()",
                "update specimen.specimen set sample_id = '0000000021'",
                "update specimen.sample_id_block set last_value = 1",
                "delete from specimen.specimen_item",
                "delete from specimen.specimen",
            ).forEach { sql ->
                shouldThrow<SQLException> { TestDatabase.appConnection().use { it.createStatement().use { s -> s.executeUpdate(sql) } } }
                    .sqlState shouldBe INSUFFICIENT_PRIVILEGE
            }
        }

        @Test
        @Verifies("REQ-SPEC-004")
        fun `staff find a sample by its checked ID, only at the sites they work at`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val first = SampleId.of(1).value
            val sample = makeLabels(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)).ids().single()

            find(bench, first).andExpect {
                status { isOk() }
                jsonPath("$.items[*].id") { value(contains(sample.toString())) }
            }
            find(bench, " $first ").andExpect { jsonPath("$.items.length()") { value(1) } }
            find(bench, SampleId.of(2).value).andExpect { jsonPath("$.items.length()") { value(0) } }
            find(bench, first.dropLast(1) + "4").andExpect { queryRefused("CheckDigit") }
            find(bench, "12345").andExpect { queryRefused("Format") }
            mvc.get(SPECIMENS) { with(bench) }.andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("SPECIMEN_QUERY_INVALID") }
            }
            mvc.get("$SPECIMENS?sampleId=$first&visitId=${UUID.randomUUID()}") { with(bench) }.andExpect { status { isBadRequest() } }

            val elsewhere = staffAt(lab, StandardRole.TECHNOLOGIST, labs.addSite(lab.tenant, "KOTH"))
            find(elsewhere, first).andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$SPECIMENS/$sample") { with(elsewhere) }.andExpect { status { isNotFound() } }
            step(elsewhere, sample, "receipt").andExpect { status { isNotFound() } }
            makeLabels(staffAt(lab, StandardRole.FRONT_DESK, labs.addSite(lab.tenant, "PUNE")), UUID.randomUUID()).andExpect {
                status { isNotFound() }
            }
            find(labs.staff(lab.tenant, StandardRole.ACCOUNTS), first).andExpect { status { isForbidden() } }

            val privacyKitOnly = labs.tenants.create(plan = "comply")
            find(labs.staff(privacyKitOnly, StandardRole.LAB_ADMIN), first).andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_FEATURE_NOT_INCLUDED") }
            }
        }

        @Test
        @Verifies("REQ-SPEC-017", "REQ-SPEC-018", "REQ-CATL-013")
        fun `a collected sample is sent at a temperature, is in transit, and is received with a warning for each test it was wrong for`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val chilled =
                labs.pricedTest(lab.tenant, "CHL", PRICE, stability = mapOf("fridgeHours" to 24, "source" to "Placeholder"))
            val any = labs.pricedTest(lab.tenant, "ANY", PRICE, stability = mapOf("roomHours" to 8, "source" to "Placeholder"))
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, chilled, any)
            val sample = makeLabels(desk, visit).ids().single()

            send(desk, sample, "room").andExpect { refused("SPECIMEN_NOT_COLLECTED") }
            step(desk, sample, "collection").andExpect { status { isOk() } }
            send(bench, sample, "room").andExpect { status { isForbidden() } }
            send(desk, sample, "room").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("in-transit") }
                jsonPath("$.sent.temperature") { value("room") }
                jsonPath("$.sent.by") { exists() }
                jsonPath("$.stabilityWarnings") { doesNotExist() }
            }
            // Sent once: a second scan, even at another temperature, changes nothing.
            send(desk, sample, "frozen").andExpect { jsonPath("$.sent.temperature") { value("room") } }
            step(bench, sample, "acceptance").andExpect { refused("SPECIMEN_NOT_RECEIVED") }

            step(bench, sample, "receipt").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("received") }
                jsonPath("$.stabilityWarnings[*].testCode") { value(contains("CHL")) }
                jsonPath("$.stabilityWarnings[0].temperature") { value("room") }
                jsonPath("$.stabilityWarnings[0].limitHours") { doesNotExist() }
            }
            step(bench, sample, "acceptance").andExpect { status { isOk() } }
            labs.audited(lab.tenant, "specimen").filter { it.startsWith("specimen.sample") } shouldContainExactly
                listOf(
                    "specimen.sample.labelled",
                    "specimen.sample.collected",
                    "specimen.sample.sent",
                    "specimen.sample.received",
                    "specimen.sample.accepted",
                )
            events.stream(SpecimenSent::class.java).filter { it.specimenId.value == sample }.count() shouldBe 1
        }

        @Test
        @Verifies("REQ-SPEC-021")
        fun `a site's samples waiting for a step are listed, and one whose tests were all cancelled waits for nothing`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val (first, second, cancelled) =
                List(3) { labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc) }
                    .map { visit -> visit to sampleOf(makeLabels(desk, visit)) }
            labs.cancelTests(desk, cancelled.first)

            waiting(bench, lab.tenant.siteId, "collection") shouldBe listOf(first.second.toString(), second.second.toString())
            step(desk, second.second, "collection").andExpect { status { isOk() } }
            step(desk, first.second, "collection").andExpect { status { isOk() } }
            waiting(bench, lab.tenant.siteId, "collection") shouldBe emptyList()
            // The one collected first has waited the longest to be received.
            waiting(bench, lab.tenant.siteId, "receipt") shouldBe listOf(second.second.toString(), first.second.toString())
            step(bench, second.second, "receipt").andExpect { status { isOk() } }
            waiting(bench, lab.tenant.siteId, "acceptance") shouldBe listOf(second.second.toString())

            val elsewhere = labs.addSite(lab.tenant, "KOTH")
            waiting(labs.staff(lab.tenant, StandardRole.LAB_ADMIN), elsewhere, "receipt") shouldBe emptyList()
            mvc.get("$WAITING?siteId=${lab.tenant.siteId.value}&step=receipt") {
                with(staffAt(lab, StandardRole.TECHNOLOGIST, elsewhere))
            }.andExpect { status { isForbidden() } }
        }

        private fun sampleOf(labels: ResultActionsDsl): UUID =
            UUID.fromString(JsonPath.read(labels.andReturn().response.contentAsString, "$.items[0].id"))

        /** The IDs of the samples at [site] that wait for [step], as [staff] are listed them. */
        private fun waiting(
            staff: RequestPostProcessor,
            site: SiteId,
            step: String,
        ): List<String> =
            JsonPath.read(
                mvc
                    .get("$WAITING?siteId=${site.value}&step=$step") { with(staff) }
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString,
                "$.items[*].id",
            )

        private fun send(
            staff: RequestPostProcessor,
            sample: UUID,
            temperature: String,
        ): ResultActionsDsl =
            mvc.put("$SPECIMENS/$sample/sending") {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("temperature" to temperature))
            }

        private fun staffAt(
            lab: PricedLab,
            role: StandardRole,
            site: SiteId,
        ): RequestPostProcessor = labs.staff(lab.tenant, role, site = site)

        private fun makeLabels(
            staff: RequestPostProcessor,
            visit: UUID,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(SPECIMENS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("visitId" to visit))
            }

        private fun step(
            staff: RequestPostProcessor,
            sample: UUID,
            step: String,
        ): ResultActionsDsl =
            mvc.put("$SPECIMENS/$sample/$step") {
                with(staff)
                with(csrfToken())
            }

        private fun find(
            staff: RequestPostProcessor,
            sampleId: String,
        ): ResultActionsDsl =
            mvc.get(SPECIMENS) {
                with(staff)
                param("sampleId", sampleId)
            }

        private fun org.springframework.test.web.servlet.MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        private fun org.springframework.test.web.servlet.MockMvcResultMatchersDsl.queryRefused(code: String) {
            status { isBadRequest() }
            jsonPath("$.code") { value("SPECIMEN_QUERY_INVALID") }
            jsonPath("$.errors[0].field") { value("sampleId") }
            jsonPath("$.errors[0].code") { value(code) }
        }

        private fun ResultActionsDsl.ids(): List<UUID> =
            JsonPath.read<List<String>>(
                andExpect {
                    status { isCreated() }
                }.andReturn().response.contentAsString,
                "$.items[*].id",
            ).map(UUID::fromString)

        private fun ResultActionsDsl.read(path: String): String = JsonPath.read(andReturn().response.contentAsString, path)

        private companion object {
            const val SPECIMENS = "/api/v1/specimen/specimens"
            const val WAITING = "/api/v1/specimen/waiting-specimens"
            const val PRICE = 20_000L
            const val BLOCK = 10_000
            const val UNIQUE_VIOLATION = "23505"
            const val CHECK_VIOLATION = "23514"
            const val INSUFFICIENT_PRIVILEGE = "42501"
        }
    }
