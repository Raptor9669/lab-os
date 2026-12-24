package com.labos.specimen.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.connect.protocol.Print
import com.labos.instruments.internal.app.OrderCacheFeed
import com.labos.platform.StandardRole
import com.labos.results.internal.app.TestResultIntake
import com.labos.specimen.events.SpecimenAccepted
import com.labos.specimen.events.SpecimenAliquoted
import com.labos.test.IntegrationTest
import com.labos.test.PricedLab
import com.labos.test.TestDatabase
import com.labos.test.TestDevices
import com.labos.test.TestLabs
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import org.awaitility.Awaitility.await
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
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Aliquots poured from accepted samples, and the tests that follow them to their own sample IDs (ADR-065). */
@IntegrationTest
@RecordApplicationEvents
internal class AliquotApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
        private val feed: OrderCacheFeed,
        private val intake: TestResultIntake,
        private val devices: TestDevices,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-SPEC-012")
        fun `the bench pours an aliquot for some of an accepted sample's tests, which follow it to its own sample ID`() {
            val lab = labs.withPricedTests()
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val sample = accepted(lab)
            val (cbc, abo) = items(bench, sample)

            pour(bench, labelled(lab), abo).andExpect { refused("SPECIMEN_NOT_ACCEPTED") }
            pour(labs.staff(lab.tenant, StandardRole.FRONT_DESK), sample, abo).andExpect { status { isForbidden() } }
            pour(bench, sample, UUID.randomUUID()).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("SPECIMEN_ALIQUOT_INVALID") }
                jsonPath("$.errors[0].field") { value("orderItemIds") }
                jsonPath("$.errors[0].code") { value("NotCarried") }
            }
            val key = UUID.randomUUID()
            val body =
                pour(bench, sample, abo, key = key)
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.aliquot.status") { value("accepted") }
                        jsonPath("$.aliquot.tube") { value("edta") }
                        jsonPath("$.aliquot.tests[*].orderItemId") { value(contains(abo.toString())) }
                        jsonPath("$.aliquot.aliquotOf.specimenId") { value(sample.toString()) }
                        jsonPath("$.aliquot.accepted.by") { exists() }
                        jsonPath("$.labelPrint") { doesNotExist() }
                    }.andReturn()
                    .response.contentAsString
            val aliquot = UUID.fromString(JsonPath.read(body, "$.aliquot.id"))
            val aliquotSampleId = JsonPath.read<String>(body, "$.aliquot.sampleId")
            val first = mvc.get("$SPECIMENS/$sample") { with(bench) }.andReturn().response.contentAsString
            aliquotSampleId shouldNotBe JsonPath.read<String>(first, "$.sampleId")
            JsonPath.read<String>(body, "$.aliquot.collected.at") shouldBe JsonPath.read(first, "$.collected.at")
            JsonPath.read<String>(body, "$.aliquot.received.at") shouldBe JsonPath.read(first, "$.received.at")
            JsonPath.read<List<String>>(first, "$.tests[*].orderItemId") shouldContainExactly listOf(cbc.toString())
            JsonPath.read<List<String>>(first, "$.aliquots[*].sampleId") shouldContainExactly listOf(aliquotSampleId)
            pour(bench, sample, abo, key = key).andExpect { jsonPath("$.aliquot.id") { value(aliquot.toString()) } }
            pour(bench, sample, abo).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("SPECIMEN_ALIQUOT_INVALID") }
            }

            awaitHolders(lab, mapOf(cbc to sample, abo to aliquot))
            // The report shows the sample's receipt, which the aliquot keeps.
            receivedAt(abo) shouldBe Instant.parse(JsonPath.read(first, "$.received.at"))
            labs.audited(lab.tenant, "specimen.sample").filter { it.endsWith(".aliquoted") } shouldContainExactly
                listOf("specimen.sample.aliquoted")
            mvc.put("$SPECIMENS/$aliquot/acceptance") {
                with(bench)
                with(csrfToken())
            }.andExpect { jsonPath("$.status") { value("accepted") } }
        }

        @Test
        @Verifies("REQ-SPEC-024")
        fun `a sample names its aliquots before it is rejected, and they stay as they are until rejected themselves`() {
            val lab = labs.withPricedTests()
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val sample = accepted(lab)
            val (_, abo) = items(bench, sample)
            val poured = pour(bench, sample, abo).andExpect { status { isCreated() } }.andReturn().response.contentAsString
            val aliquot = UUID.fromString(JsonPath.read(poured, "$.aliquot.id"))
            val aliquotSampleId = JsonPath.read<String>(poured, "$.aliquot.sampleId")

            find(bench, sample).andExpect {
                jsonPath("$.status") { value("accepted") }
                jsonPath("$.aliquots[*].sampleId") { value(contains(aliquotSampleId)) }
            }
            reject(bench, sample).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("rejected") }
                jsonPath("$.aliquots[*].sampleId") { value(contains(aliquotSampleId)) }
            }
            find(bench, aliquot).andExpect {
                jsonPath("$.status") { value("accepted") }
                jsonPath("$.tests[*].orderItemId") { value(contains(abo.toString())) }
            }
            reject(bench, aliquot).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("rejected") }
            }
        }

        @Test
        @Verifies("REQ-SPEC-012")
        fun `an aliquot's label prints as it is poured, on a printer at its site`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val sample = accepted(lab)
            val (_, abo) = items(bench, sample)
            val agent = devices.agent(lab.tenant, admin)
            val printer = devices.printer(admin, agent.deviceId)

            pour(bench, sample, abo, printer = UUID.randomUUID()).andExpect { status { isNotFound() } }
            agent.connect().use { channel ->
                channel.hello()
                val body =
                    pour(bench, sample, abo, printer = printer)
                        .andExpect {
                            status { isCreated() }
                            jsonPath("$.labelPrint.printer.id") { value(printer.toString()) }
                        }.andReturn()
                        .response.contentAsString
                val sampleId = JsonPath.read<String>(body, "$.aliquot.sampleId")
                JsonPath.read<List<String>>(body, "$.labelPrint.sampleIds") shouldContainExactly listOf(sampleId)
                val (message, print) = channel.next<Print>()
                message.id.toString() shouldBe JsonPath.read(body, "$.labelPrint.printJobId")
                String(print.bytes(), StandardCharsets.US_ASCII) shouldContain "^BCN,60,N,N,N,A^FD$sampleId^FS"
            }
            labs.audited(lab.tenant, "specimen.label") shouldContainExactly listOf("specimen.label.printed")
        }

        @Test
        @Verifies("REQ-SPEC-012")
        fun `a test belongs to the latest tube poured for it, whichever order the modules hear of the pours`() {
            val lab = labs.withPricedTests()
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val sample = accepted(lab)
            val (cbc, abo) = items(bench, sample)
            val whole = poured(bench, sample, cbc, abo)
            val part = poured(bench, whole, abo)
            awaitHolders(lab, mapOf(cbc to whole, abo to part))

            // Heard again, newest first, by modules that had heard of none of them.
            listOf(
                "results.result_revision",
                "results.result",
                "results.test_result",
                "instruments.accepted_test",
                "instruments.accepted_sample",
            ).forEach {
                TestDatabase.executeAsOwner("delete from $it where tenant_id = '${lab.tenant.tenantId}'")
            }
            val accepted = events.stream(SpecimenAccepted::class.java).toList().single { it.specimenId.value == sample }
            val pours = events.stream(SpecimenAliquoted::class.java).toList().sortedByDescending { it.occurredAt }
            lab.tenant.asSystem {
                pours.forEach {
                    feed.aliquoted(it)
                    intake.aliquoted(it)
                }
                feed.accepted(accepted)
                intake.accepted(accepted.specimenId)
            }
            holders(lab) shouldContainExactly
                mapOf("instruments" to mapOf(cbc to whole, abo to part), "results" to mapOf(cbc to whole, abo to part))
        }

        /** The order items of [sample], by test: the blood count's, then the blood group's. */
        private fun items(
            staff: RequestPostProcessor,
            sample: UUID,
        ): Pair<UUID, UUID> {
            val body = mvc.get("$SPECIMENS/$sample") { with(staff) }.andReturn().response.contentAsString

            fun item(code: String) =
                UUID.fromString(
                    JsonPath.read<List<String>>(body, "$.tests[?(@.code == '$code')].orderItemId").single(),
                )
            return item("CBC") to item("ABO")
        }

        private fun poured(
            bench: RequestPostProcessor,
            sample: UUID,
            vararg items: UUID,
        ): UUID =
            UUID.fromString(
                JsonPath.read(
                    pour(bench, sample, *items).andExpect { status { isCreated() } }.andReturn().response.contentAsString,
                    "$.aliquot.id",
                ),
            )

        /** Waits until both results and instruments hold each order item of [expected] on its sample. */
        private fun awaitHolders(
            lab: PricedLab,
            expected: Map<UUID, UUID>,
        ) {
            await().atMost(WAIT).until { holders(lab) == mapOf("instruments" to expected, "results" to expected) }
        }

        /** When the lab received the sample of [item]'s test result, as results keeps it. */
        private fun receivedAt(item: UUID): Instant =
            TestDatabase.ownerConnection().use { connection ->
                connection.prepareStatement("select received_at from results.test_result where order_item_id = ?").use { statement ->
                    statement.setObject(1, item)
                    statement.executeQuery().use { rows ->
                        check(rows.next()) { "No test result for $item" }
                        rows.getObject(1, java.time.OffsetDateTime::class.java).toInstant()
                    }
                }
            }

        /** The sample that holds each order item, in instruments' order cache and in results. */
        private fun holders(lab: PricedLab): Map<String, Map<UUID, UUID>> =
            mapOf("instruments" to "instruments.accepted_test", "results" to "results.test_result").mapValues { (_, table) ->
                TestDatabase.ownerConnection().use { connection ->
                    connection.prepareStatement("select order_item_id, specimen_id from $table where tenant_id = ?").use { statement ->
                        statement.setObject(1, lab.tenant.tenantId.value)
                        statement.executeQuery().use { rows ->
                            buildMap { while (rows.next()) put(rows.getObject(1, UUID::class.java), rows.getObject(2, UUID::class.java)) }
                        }
                    }
                }
            }

        private fun labelled(lab: PricedLab): UUID {
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, lab.abo)
            val made =
                mvc
                    .post(SPECIMENS) {
                        with(desk)
                        with(csrfToken())
                        header("Idempotency-Key", UUID.randomUUID())
                        contentType = MediaType.APPLICATION_JSON
                        content = json.writeValueAsString(mapOf("visitId" to visit))
                    }.andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString
            return UUID.fromString(JsonPath.read<List<String>>(made, "$.items[*].id").single())
        }

        private fun accepted(lab: PricedLab): UUID =
            labelled(lab).also { sample ->
                step(labs.staff(lab.tenant, StandardRole.FRONT_DESK), sample, "collection")
                listOf("receipt", "acceptance").forEach { step(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), sample, it) }
            }

        private fun step(
            staff: RequestPostProcessor,
            sample: UUID,
            step: String,
        ) {
            mvc
                .put("$SPECIMENS/$sample/$step") {
                    with(staff)
                    with(csrfToken())
                }.andExpect { status { isOk() } }
        }

        private fun find(
            staff: RequestPostProcessor,
            sample: UUID,
        ): ResultActionsDsl = mvc.get("$SPECIMENS/$sample") { with(staff) }

        private fun reject(
            bench: RequestPostProcessor,
            sample: UUID,
        ): ResultActionsDsl =
            mvc.put("$SPECIMENS/$sample/rejection") {
                with(bench)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("reason" to "haemolysed"))
            }

        private fun pour(
            bench: RequestPostProcessor,
            sample: UUID,
            vararg items: UUID,
            key: UUID = UUID.randomUUID(),
            printer: UUID? = null,
        ): ResultActionsDsl =
            mvc.post("$SPECIMENS/$sample/aliquots") {
                with(bench)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(mapOf("orderItemIds" to items.toList()) + listOfNotNull(printer?.let { "printerId" to it }))
            }

        private fun org.springframework.test.web.servlet.MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        private companion object {
            const val SPECIMENS = "/api/v1/specimen/specimens"
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
