package com.labos.orders.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.orders.events.VisitCreated
import com.labos.platform.IST
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.PricedLab
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.startsWith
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
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Visits and the tests ordered at them (ADR-039). */
@IntegrationTest
@RecordApplicationEvents
internal class VisitApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-ORDR-001", "REQ-ORDR-002", "REQ-ORDR-003")
        fun `the desk makes a visit with its tests at their prices, numbered for the site and day`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)

            val created =
                lab.createVisit(desk, patient, lab.abo, lab.cbc, pregnant = true).andExpect {
                    status { isCreated() }
                    header { string("Location", startsWith("$VISITS/")) }
                    jsonPath("$.number") { value("${lab.siteCode}-${today()}-0001") }
                    jsonPath("$.site.code") { value(lab.siteCode) }
                    jsonPath("$.priority") { value("routine") }
                    jsonPath("$.patient.id") { value(patient.toString()) }
                    jsonPath("$.patient.number") { exists() }
                    jsonPath("$.patient.fullName") { value("Test Patient") }
                    jsonPath("$.patient.sex") { value("female") }
                    jsonPath("$.patient.birthDate") { value("${TestLabs.BIRTH_YEAR}-07-01") }
                    jsonPath("$.patient.birthDateApproximate") { value(true) }
                    jsonPath("$.patient.pregnant") { value(true) }
                    jsonPath("$.items[*].testCode") { value(contains("ABO", "CBC")) }
                    jsonPath("$.items[*].line") { value(contains(1, 2)) }
                    jsonPath("$.items[*].amountPaise") { value(contains(15_050, 45_000)) }
                    jsonPath("$.items[*].status") { value(contains("ordered", "ordered")) }
                    jsonPath("$.items[1].testName") { value("Complete blood count") }
                    jsonPath("$.totalPaise") { value(60_050) }
                    jsonPath("$.createdAt") { exists() }
                }
            val visit = created.id()
            lab.createVisit(desk, patient, lab.cbc).andExpect {
                jsonPath("$.number") { value("${lab.siteCode}-${today()}-0002") }
                jsonPath("$.patient.pregnant") { doesNotExist() }
            }

            mvc.get("$VISITS/$visit") { with(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)) }.andExpect {
                status { isOk() }
                jsonPath("$.number") { value("${lab.siteCode}-${today()}-0001") }
            }
            mvc.get("$VISITS?patientId=$patient") { with(desk) }.andExpect {
                jsonPath("$.items[*].number") { value(contains("${lab.siteCode}-${today()}-0002", "${lab.siteCode}-${today()}-0001")) }
            }
            labs.audited(lab.tenant, "orders") shouldContainExactly listOf("orders.visit.created", "orders.visit.created")
            labs.visitsThisMonth(lab.tenant) shouldBe 2
            val published = events.stream(VisitCreated::class.java).toList().filter { it.tenantId == lab.tenant.tenantId }
            published.map { it.items.size } shouldContainExactly listOf(2, 1)
            published.first().visitId.value shouldBe visit
        }

        @Test
        @Verifies("REQ-ORDR-001", "REQ-ORDR-003")
        fun `a retried visit is made once, and each site numbers its own visits`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val key = UUID.randomUUID()
            val first = lab.createVisit(desk, patient, lab.cbc, key = key).andExpect { status { isCreated() } }.id()
            lab.createVisit(desk, patient, lab.cbc, key = key).andExpect { status { isCreated() } }.id() shouldBe first

            val other = labs.addSite(lab.tenant, "KOTH")
            lab.createVisit(desk, patient, lab.cbc, site = other).andExpect {
                jsonPath("$.number") { value("KOTH-${today()}-0001") }
                jsonPath("$.site.code") { value("KOTH") }
            }
            labs.visitsThisMonth(lab.tenant) shouldBe 2
        }

        @Test
        @Verifies("REQ-ORDR-001")
        fun `a visit names each thing it can't accept, and a closed site takes none`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val unpriced = labs.catalog.orderable(lab.tenant, "TSH")
            val draftOnly = labs.catalog.draft(lab.tenant, "ESR")

            lab.createVisit(desk, UUID.randomUUID(), lab.cbc, unpriced, draftOnly, lab.cbc).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("ORDERS_VISIT_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("patientId", "testIds[1]", "testIds[2]", "testIds[3]")) }
                jsonPath("$.errors[*].code") { value(contains("Unknown", "NotPriced", "NotOrderable", "Duplicate")) }
            }
            lab.createVisit(desk, patient, site = SiteId(UUID.randomUUID())).andExpect { status { isBadRequest() } }

            TestDatabase.executeAsOwner("update platform.site set status = 'closed' where id = '${lab.tenant.siteId}'")
            lab.createVisit(desk, patient, lab.cbc).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("ORDERS_SITE_CLOSED") }
            }
            labs.audited(lab.tenant, "orders") shouldBe emptyList()
            labs.visitsThisMonth(lab.tenant) shouldBe 0
        }

        @Test
        @Verifies("REQ-ORDR-001")
        fun `staff make and see visits only where they work, and only on a plan with visits`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val other = labs.addSite(lab.tenant, "KOTH")
            val elsewhere = lab.createVisit(desk, patient, lab.cbc, site = other).andExpect { status { isCreated() } }.id()
            val atMain = labs.staff(lab.tenant, StandardRole.FRONT_DESK, site = lab.tenant.siteId)

            lab.createVisit(atMain, patient, lab.cbc, site = other).andExpect { status { isForbidden() } }
            mvc.get("$VISITS/$elsewhere") { with(atMain) }.andExpect { status { isNotFound() } }
            mvc.get("$VISITS?patientId=$patient") { with(atMain) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            lab.createVisit(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), patient, lab.cbc).andExpect { status { isForbidden() } }

            val privacyKitOnly = labs.tenants.create(plan = "comply")
            mvc.get("$VISITS?patientId=$patient") { with(labs.staff(privacyKitOnly, StandardRole.LAB_ADMIN)) }.andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_FEATURE_NOT_INCLUDED") }
            }
        }

        @Test
        @Verifies("REQ-ORDR-002")
        fun `the database refuses to change a visit, its copy of the patient or its prices`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            lab.createVisit(desk, labs.patient(desk), lab.cbc).andExpect { status { isCreated() } }

            listOf(
                "update orders.visit set patient_name = 'Someone Else'",
                "update orders.order_item set amount_paise = 1",
                "delete from orders.order_item",
                "delete from orders.visit",
            ).forEach { sql ->
                shouldThrow<SQLException> { TestDatabase.appConnection().use { it.createStatement().use { s -> s.executeUpdate(sql) } } }
                    .sqlState shouldBe INSUFFICIENT_PRIVILEGE
            }
        }

        @Test
        @Verifies("REQ-ORDR-004", "REQ-PRIC-005")
        fun `a visit is priced on the card the desk chose, with the reference it asks for, and keeps the card as it was`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val card = labs.rateCard(lab.tenant, "CGHS Delhi", mapOf(lab.cbc to 30_000), referenceLabel = "CGHS card number")

            val visit =
                lab.createVisit(desk, patient, lab.cbc, rateCard = card, reference = "  DL/2027/00123 ").andExpect {
                    status { isCreated() }
                    jsonPath("$.items[0].amountPaise") { value(30_000) }
                    jsonPath("$.totalPaise") { value(30_000) }
                    jsonPath("$.rateCard.id") { value(card.toString()) }
                    jsonPath("$.rateCard.kind") { value("scheme") }
                    jsonPath("$.rateCard.name") { value("CGHS Delhi") }
                    jsonPath("$.rateCard.referenceLabel") { value("CGHS card number") }
                    jsonPath("$.rateCard.reference") { value("DL/2027/00123") }
                }.id()
            lab.createVisit(desk, patient, lab.cbc).andExpect { jsonPath("$.rateCard") { doesNotExist() } }

            // Renamed and retired later, the card still reads as it was on the visit, and prices no new one.
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            mvc.put("/api/v1/pricing/rate-cards/$card") {
                with(admin)
                with(csrfToken())
                header("If-Match", "\"0\"")
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("name" to "CGHS (old)", "status" to "retired", "unlistedTests" to "refused"))
            }.andExpect { status { isOk() } }
            mvc.get("$VISITS/$visit") { with(desk) }.andExpect { jsonPath("$.rateCard.name") { value("CGHS Delhi") } }
            lab.createVisit(desk, patient, lab.cbc, rateCard = card, reference = "DL/2027/00123").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("ORDERS_VISIT_INVALID") }
                jsonPath("$.errors[0].field") { value("rateCardId") }
                jsonPath("$.errors[0].code") { value("Unavailable") }
            }
        }

        @Test
        @Verifies("REQ-ORDR-004")
        fun `a visit on a card names a missing or malformed reference, one the card doesn't ask for, and a test it doesn't price`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val asking = labs.rateCard(lab.tenant, "ECHS", mapOf(lab.cbc to 30_000), referenceLabel = "ECHS card number")
            val plain = labs.rateCard(lab.tenant, "Acme Steel", mapOf(lab.cbc to 35_000), kind = "corporate")

            fun refused(
                card: UUID?,
                reference: String?,
                vararg tests: UUID,
            ) = lab.createVisit(desk, patient, *tests, rateCard = card, reference = reference).andExpect { status { isBadRequest() } }

            refused(asking, null, lab.cbc).andExpect { jsonPath("$.errors[0].code") { value("Required") } }
            refused(asking, "<script>", lab.cbc).andExpect {
                jsonPath("$.errors[0].field") { value("rateCardReference") }
                jsonPath("$.errors[0].code") { value("Format") }
            }
            refused(plain, "EMP-1", lab.cbc).andExpect { jsonPath("$.errors[0].code") { value("NotAllowed") } }
            refused(null, "EMP-1", lab.cbc).andExpect { jsonPath("$.errors[0].code") { value("NotAllowed") } }
            refused(plain, null, lab.cbc, lab.abo).andExpect {
                jsonPath("$.errors[0].field") { value("testIds[1]") }
                jsonPath("$.errors[0].code") { value("NotPriced") }
            }
            labs.visitsThisMonth(lab.tenant) shouldBe 0
        }

        @Test
        @Verifies("REQ-ORDR-005")
        fun `a package ordered at a visit becomes its tests, at the package's price, and keeps it as it was`() {
            val lab = labs.withPricedTests()
            val tsh = labs.pricedTest(lab.tenant, "TSH", 30_000)
            val esr = labs.pricedTest(lab.tenant, "ESR", 10_000)
            val pkg = labs.pricedPackage(lab.tenant, "HC", listOf(lab.cbc, lab.abo), amountPaise = 50_000)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)

            val visit =
                lab.createVisit(desk, patient, tsh, esr, packages = listOf(pkg)).andExpect {
                    status { isCreated() }
                    jsonPath("$.items[*].testCode") { value(contains("TSH", "ESR", "CBC", "ABO")) }
                    jsonPath("$.items[*].line") { value(contains(1, 2, 3, 4)) }
                    jsonPath("$.items[0].amountPaise") { value(30_000) }
                    jsonPath("$.items[0].packageLine") { doesNotExist() }
                    jsonPath("$.items[2].amountPaise") { doesNotExist() }
                    jsonPath("$.items[*].packageLine") { value(contains(1, 1)) }
                    jsonPath("$.packages[0].line") { value(1) }
                    jsonPath("$.packages[0].code") { value("HC") }
                    jsonPath("$.packages[0].name") { value("Package HC") }
                    jsonPath("$.packages[0].amountPaise") { value(50_000) }
                    jsonPath("$.totalPaise") { value(90_000) }
                }.id()
            val published = events.stream(VisitCreated::class.java).toList().single { it.visitId.value == visit }
            published.items.size shouldBe 4

            // A later price doesn't change the visit.
            labs.pricedPackage(lab.tenant, "HC2", listOf(tsh, esr), amountPaise = 1)
            mvc.get("$VISITS/$visit") { with(desk) }.andExpect {
                jsonPath("$.packages[0].amountPaise") { value(50_000) }
                jsonPath("$.totalPaise") { value(90_000) }
            }
            lab.createVisit(desk, patient, lab.cbc, packages = listOf(pkg)).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("testIds[0]") }
                jsonPath("$.errors[0].code") { value("Duplicate") }
            }
            lab.createVisit(desk, patient, packages = listOf(UUID.randomUUID())).andExpect {
                jsonPath("$.errors[0].field") { value("packageIds[0]") }
                jsonPath("$.errors[0].code") { value("NotOrderable") }
            }
            lab.createVisit(desk, patient).andExpect {
                jsonPath("$.errors[0].field") { value("testIds") }
                jsonPath("$.errors[0].code") { value("Size") }
            }
        }

        private fun PricedLab.createVisit(
            staff: RequestPostProcessor,
            patient: UUID,
            vararg tests: UUID,
            site: SiteId = tenant.siteId,
            pregnant: Boolean? = null,
            key: UUID = UUID.randomUUID(),
            rateCard: UUID? = null,
            reference: String? = null,
            packages: List<UUID> = emptyList(),
            referredBy: UUID? = null,
        ): ResultActionsDsl =
            mvc.post(VISITS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf(
                            "siteId" to site.value,
                            "patientId" to patient,
                            "priority" to "routine",
                            "testIds" to tests.toList(),
                            "packageIds" to packages.takeIf { it.isNotEmpty() },
                            "pregnant" to pregnant,
                            "rateCardId" to rateCard,
                            "rateCardReference" to reference,
                            "referringPractitionerId" to referredBy,
                        ).filterValues { it != null },
                    )
            }

        @Test
        @Verifies("REQ-ORDR-006")
        fun `a visit names its referring doctor as they were, and refuses a practitioner the lab doesn't have`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val doctor =
                mvc
                    .post("/api/v1/identity/practitioners") {
                        with(desk)
                        with(csrfToken())
                        header("Idempotency-Key", UUID.randomUUID())
                        contentType = MediaType.APPLICATION_JSON
                        content =
                            json.writeValueAsString(
                                mapOf(
                                    "fullName" to "Anil Fixturemehta",
                                    "qualification" to "MBBS",
                                    "registerKind" to "medical",
                                    "registerState" to "IN-HR",
                                    "registrationNumber" to "HMC-1001",
                                ),
                            )
                    }.andExpect { status { isCreated() } }
                    .id()

            val visit =
                lab.createVisit(desk, patient, lab.cbc, referredBy = doctor).andExpect {
                    status { isCreated() }
                    jsonPath("$.referringDoctor.practitionerId") { value(doctor.toString()) }
                    jsonPath("$.referringDoctor.fullName") { value("Anil Fixturemehta") }
                    jsonPath("$.referringDoctor.qualification") { value("MBBS") }
                }.id()
            mvc.get("$VISITS/$visit") { with(desk) }.andExpect { jsonPath("$.referringDoctor.fullName") { value("Anil Fixturemehta") } }
            lab.createVisit(desk, patient, lab.cbc).andExpect { jsonPath("$.referringDoctor") { doesNotExist() } }
            lab.createVisit(desk, patient, lab.cbc, referredBy = UUID.randomUUID()).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("referringPractitionerId") }
                jsonPath("$.errors[0].code") { value("Unknown") }
            }
        }

        @Test
        @Verifies("REQ-ORDR-011")
        fun `the desk corrects a visit's referring doctor with a reason, and the visit keeps each correction`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val first = practitioner(desk, "Anil Fixturemehta", "HMC-1101")
            val second = practitioner(desk, "Anil Fixturemenon", "HMC-1102")
            val visit = lab.createVisit(desk, patient, lab.cbc, referredBy = first).andExpect { status { isCreated() } }.id()

            correct(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), visit, second, "Wrong doctor").andExpect { status { isForbidden() } }
            correct(desk, visit, first, " ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("ORDERS_REFERRER_CORRECTION_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("reason", "referringPractitionerId")) }
                jsonPath("$.errors[*].code") { value(contains("Required", "Unchanged")) }
            }
            correct(desk, visit, UUID.randomUUID(), "Wrong doctor").andExpect { jsonPath("$.errors[0].code") { value("Unknown") } }
            correct(desk, visit, second, "The desk chose a doctor of the same name").andExpect {
                status { isCreated() }
                jsonPath("$.referringDoctor.fullName") { value("Anil Fixturemenon") }
                jsonPath("$.referrerCorrections[0].previous.fullName") { value("Anil Fixturemehta") }
                jsonPath("$.referrerCorrections[0].corrected.fullName") { value("Anil Fixturemenon") }
                jsonPath("$.referrerCorrections[0].reason") { value("The desk chose a doctor of the same name") }
                jsonPath("$.referrerCorrections[0].correctedBy") { exists() }
            }
            correct(desk, visit, null, "The patient came on their own").andExpect {
                status { isCreated() }
                jsonPath("$.referringDoctor") { doesNotExist() }
                jsonPath("$.referrerCorrections[1].previous.fullName") { value("Anil Fixturemenon") }
                jsonPath("$.referrerCorrections[1].corrected") { doesNotExist() }
            }
            labs.audited(lab.tenant, "orders") shouldContain "orders.visit.referrer-corrected"
        }

        private fun correct(
            staff: RequestPostProcessor,
            visit: UUID,
            practitioner: UUID?,
            reason: String,
        ): ResultActionsDsl =
            mvc.post("$VISITS/$visit/referrer-corrections") {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf("referringPractitionerId" to practitioner, "reason" to reason).filterValues {
                            it != null
                        },
                    )
            }

        private fun practitioner(
            desk: RequestPostProcessor,
            name: String,
            registration: String,
        ): UUID =
            mvc
                .post("/api/v1/identity/practitioners") {
                    with(desk)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        json.writeValueAsString(
                            mapOf(
                                "fullName" to name,
                                "qualification" to "MBBS",
                                "registerKind" to "medical",
                                "registerState" to "IN-HR",
                                "registrationNumber" to registration,
                            ),
                        )
                }.andExpect { status { isCreated() } }
                .id()

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private fun today(): String = LocalDate.now(IST).format(DateTimeFormatter.ofPattern("yyMMdd"))

        private companion object {
            const val VISITS = "/api/v1/orders/visits"
            const val INSUFFICIENT_PRIVILEGE = "42501"
        }
    }
