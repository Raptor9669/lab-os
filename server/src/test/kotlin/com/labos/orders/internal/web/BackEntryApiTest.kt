package com.labos.orders.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.IST
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.PricedLab
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Visits registered on paper during an outage, back-entered and reviewed (ADR-092). */
@IntegrationTest
internal class BackEntryApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-ORDR-012")
        fun `the desk back-enters a paper visit with its real time, within 7 days, and it takes today's number`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val now = Instant.now()

            create(desk, lab, patient, now.minus(8, ChronoUnit.DAYS), "DT-0042").andExpect {
                invalid("backEntry.occurredAt", "Range")
            }
            create(desk, lab, patient, now.plus(1, ChronoUnit.HOURS), "DT-0042").andExpect {
                invalid("backEntry.occurredAt", "Range")
            }
            create(desk, lab, patient, now.minus(1, ChronoUnit.HOURS), "DT 42!").andExpect {
                invalid("backEntry.paperReference", "Format")
            }
            // The phlebotomist makes visits, but doesn't back-enter them.
            create(labs.staff(lab.tenant, StandardRole.PHLEBOTOMIST), lab, patient, now.minus(1, ChronoUnit.HOURS), "DT-0042").andExpect {
                status { isForbidden() }
            }

            val occurredAt = now.minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS)
            create(desk, lab, patient, occurredAt, " DT-0042 ").andExpect {
                status { isCreated() }
                jsonPath("$.number") { value(startsWith("${lab.siteCode}-${LocalDate.now(IST).format(DAY)}-")) }
                jsonPath("$.totalPaise") { exists() }
                jsonPath("$.backEntry.occurredAt") { value(occurredAt.toString()) }
                jsonPath("$.backEntry.paperReference") { value("DT-0042") }
                jsonPath("$.backEntry.recordedAt") { exists() }
                jsonPath("$.backEntry.recordedBy") { exists() }
                jsonPath("$.backEntry.reviewed") { value(false) }
            }
        }

        @Test
        @Verifies("REQ-ORDR-017")
        fun `a paper bill number is back-entered once at a site, and a visit with none is never refused for it`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val occurredAt = Instant.now().minus(1, ChronoUnit.HOURS)
            create(desk, lab, patient, occurredAt, "DT-0042").andExpect { status { isCreated() } }

            create(desk, lab, patient, occurredAt, "DT-0042").andExpect { invalid("backEntry.paperReference", "Used") }
            create(desk, lab, labs.patient(desk), occurredAt, " DT-0042 ").andExpect { invalid("backEntry.paperReference", "Used") }
            create(desk, lab, patient, occurredAt, "DT-0043").andExpect { status { isCreated() } }
            create(desk, lab, patient, occurredAt, null).andExpect { status { isCreated() } }
            create(desk, lab, patient, occurredAt, null).andExpect { status { isCreated() } }
        }

        @Test
        @Verifies("REQ-ORDR-013")
        fun `the lab admin reviews each back-entered visit once, with a note`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val occurredAt = Instant.now().minus(1, ChronoUnit.DAYS)
            val first = id(create(desk, lab, patient, occurredAt, "DT-0001"))
            val second = id(create(desk, lab, patient, occurredAt, null))
            val live = labs.visit(desk, patient, lab.tenant.siteId, lab.cbc)

            mvc.get(AWAITING) { with(desk) }.andExpect { status { isForbidden() } }
            mvc.get(AWAITING) { with(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].id") { value(contains(first.toString(), second.toString())) }
            }

            review(admin, first, "x".repeat(NOTE + 1)).andExpect { invalid("note", "Size") }
            review(desk, first, null).andExpect { status { isForbidden() } }
            review(admin, live, null).andExpect { status { isNotFound() } }
            review(admin, first, "Checked against the paper form").andExpect {
                status { isOk() }
                jsonPath("$.backEntry.reviewed") { value(true) }
                jsonPath("$.backEntry.reviewedAt") { exists() }
                jsonPath("$.backEntry.reviewedBy") { exists() }
                jsonPath("$.backEntry.reviewNote") { value("Checked against the paper form") }
            }
            review(admin, first, null).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("ORDERS_BACK_ENTRY_REVIEWED") }
            }
            mvc.get(AWAITING) { with(admin) }.andExpect { jsonPath("$.items[*].id") { value(contains(second.toString())) } }
            labs.audited(lab.tenant, "orders.visit") shouldContainExactly
                listOf("orders.visit.created", "orders.visit.created", "orders.visit.created", "orders.visit.back-entry-reviewed")
        }

        private fun create(
            desk: RequestPostProcessor,
            lab: PricedLab,
            patient: UUID,
            occurredAt: Instant,
            paperReference: String?,
        ): ResultActionsDsl =
            mvc.post(VISITS) {
                with(desk)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf(
                            "siteId" to lab.tenant.siteId.value,
                            "patientId" to patient,
                            "priority" to "routine",
                            "testIds" to listOf(lab.cbc),
                            "backEntry" to mapOf("occurredAt" to occurredAt.toString(), "paperReference" to paperReference),
                        ),
                    )
            }

        private fun review(
            admin: RequestPostProcessor,
            visit: UUID,
            note: String?,
        ): ResultActionsDsl =
            mvc.put("$VISITS/$visit/back-entry/review") {
                with(admin)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("note" to note))
            }

        private fun org.springframework.test.web.servlet.MockMvcResultMatchersDsl.invalid(
            field: String,
            reason: String,
        ) {
            status { isBadRequest() }
            jsonPath("$.errors[0].field") { value(field) }
            jsonPath("$.errors[0].code") { value(reason) }
        }

        private fun id(created: ResultActionsDsl): UUID =
            UUID.fromString(JsonPath.read(created.andExpect { status { isCreated() } }.andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val VISITS = "/api/v1/orders/visits"
            const val AWAITING = "/api/v1/orders/back-entries"
            const val NOTE = 500
            val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyMMdd")
        }
    }
