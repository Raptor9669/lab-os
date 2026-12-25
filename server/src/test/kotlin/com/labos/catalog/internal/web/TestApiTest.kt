package com.labos.catalog.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.catalog.events.TestVersionActivated
import com.labos.platform.StandardRole
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestSignIn
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.jooq.DSLContext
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
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.sql.SQLException
import java.util.UUID

/** The lab's tests, changed only through versions the pathologist approves (ADR-037). */
@IntegrationTest
@RecordApplicationEvents
internal class TestApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
        private val json: JsonMapper,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-CATL-017")
        fun `a version whose ranges leave someone out is approved only with why that is right`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val pathologist = staff(lab, StandardRole.SIGNATORY)
            val adults = cbc(parameters = listOf(hb(range("female", ADULT, null, 12.0, 15.5), range("male", 0, null, 13.0, 17.0))))
            val test =
                create(admin, "HBA", adults)
                    .andExpect {
                        jsonPath("$.draft.parameters[0].rangeGaps.length()") { value(1) }
                        jsonPath("$.draft.parameters[0].rangeGaps[0].sex") { value("female") }
                        jsonPath("$.draft.parameters[0].rangeGaps[0].ageFromDays") { value(0) }
                        jsonPath("$.draft.parameters[0].rangeGaps[0].ageToDays") { value(ADULT) }
                    }.id()

            listOf(null, "  ").forEach { reason ->
                review(pathologist, test, 1, "approve", rangeGapsReason = reason).andExpect {
                    status { isUnprocessableContent() }
                    jsonPath("$.code") { value("CATALOG_TEST_RANGE_GAPS") }
                }
            }
            review(pathologist, test, 1, "approve", rangeGapsReason = " Offered to women, and to men of any age ").andExpect {
                status { isOk() }
                jsonPath("$.active.rangeGapsReason") { value("Offered to women, and to men of any age") }
                jsonPath("$.active.parameters[0].rangeGaps.length()") { value(1) }
            }

            // Nothing is left out here, so nothing is kept to explain it.
            val whole = create(admin, "CBC", cbc()).andExpect { jsonPath("$.draft.parameters[0].rangeGaps") { doesNotExist() } }.id()
            review(pathologist, whole, 1, "approve", rangeGapsReason = "Not needed").andExpect {
                status { isOk() }
                jsonPath("$.active.rangeGapsReason") { doesNotExist() }
            }
        }

        @Test
        @Verifies("REQ-CATL-004", "REQ-CATL-005")
        fun `the admin writes a test, the pathologist approves it, and it is active from then`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val pathologistAccount = tenants.addStaff(lab, StandardRole.SIGNATORY)
            val pathologist = signIn.asStaff(lab, pathologistAccount)

            val created =
                create(admin, "cbc", cbc()).andExpect {
                    status { isCreated() }
                    header { string("ETag", "\"1\"") }
                    jsonPath("$.code") { value("CBC") }
                    jsonPath("$.version") { value(1) }
                    jsonPath("$.active") { doesNotExist() }
                    jsonPath("$.draft.number") { value(1) }
                    jsonPath("$.draft.status") { value("draft") }
                    jsonPath("$.draft.parameters[*].code") { value(contains("HB", "TLC", "ABO")) }
                    jsonPath("$.draft.parameters[0].baseTest.loinc") { value("718-7") }
                    jsonPath("$.draft.parameters[0].baseTest.unit") { value("g/dL") }
                    jsonPath("$.draft.parameters[0].ranges[0].sex") { value("female") }
                    jsonPath("$.draft.parameters[0].ranges[0].low") { value(12.0) }
                    jsonPath("$.draft.parameters[2].decimals") { doesNotExist() }
                }.id()

            review(pathologist, created, 1, "approve", "Ranges from the kit insert").andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.version") { value(2) }
                jsonPath("$.draft") { doesNotExist() }
                jsonPath("$.active.number") { value(1) }
                jsonPath("$.active.status") { value("approved") }
                jsonPath("$.active.approvedBy") { value("Staff ${pathologistAccount.subject.takeLast(NAME_SUFFIX)}") }
                jsonPath("$.active.reviewNote") { value("Ranges from the kit insert") }
                jsonPath("$.active.approvedAt") { exists() }
            }
            mvc.get(TESTS) { with(staff(lab, StandardRole.TECHNOLOGIST)) }.andExpect {
                status { isOk() }
                jsonPath("$.items[0].code") { value("CBC") }
                jsonPath("$.items[0].name") { value("Complete blood count") }
                jsonPath("$.items[0].activeVersion") { value(1) }
                jsonPath("$.items[0].draftStatus") { doesNotExist() }
            }
            val activated = events.stream(TestVersionActivated::class.java).toList().filter { it.tenantId == lab.tenantId }
            activated.map { it.code to it.number } shouldContainExactly listOf("CBC" to 1)
            audited(lab) shouldContainExactly listOf("catalog.test.created", "catalog.test-version.approved")
        }

        @Test
        @Verifies("REQ-CATL-022")
        fun `possible values are saved with the draft and approved with the version`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val bounded = hb(range("any", 0, null, 12.0, 17.0)) + ("possible" to mapOf("high" to 30, "source" to "Placeholder"))

            val test =
                create(admin, "hb", cbc(parameters = listOf(bounded))).andExpect {
                    status { isCreated() }
                    jsonPath("$.draft.parameters[0].possible.high") { value(30) }
                    jsonPath("$.draft.parameters[0].possible.low") { doesNotExist() }
                    jsonPath("$.draft.parameters[0].possible.source") { value("Placeholder") }
                }.id()
            review(staff(lab, StandardRole.SIGNATORY), test, 1, "approve").andExpect {
                status { isOk() }
                jsonPath("$.active.parameters[0].possible.high") { value(30) }
            }
            create(
                admin,
                "hb2",
                cbc(parameters = listOf(bounded + ("possible" to mapOf("high" to 16, "source" to "Placeholder")))),
            ).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("parameters[0].possible.high") }
                jsonPath("$.errors[0].code") { value("InsideRange") }
            }
        }

        @Test
        @Verifies("REQ-CATL-004")
        fun `a change is a new draft, and the active version stays until the pathologist approves it`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val pathologist = staff(lab, StandardRole.SIGNATORY)
            val test = create(admin, "CBC", cbc()).id()
            review(pathologist, test, 1, "approve").andExpect { status { isOk() } }

            // A copy from before the approval would base the change on what the test was.
            saveDraft(admin, test, 1, cbc(name = "CBC with DLC")).andExpect { status { isPreconditionFailed() } }
            saveDraft(admin, test, 2, cbc(name = "CBC with DLC")).andExpect {
                status { isOk() }
                header { string("ETag", "\"3\"") }
                jsonPath("$.active.number") { value(1) }
                jsonPath("$.active.name") { value("Complete blood count") }
                jsonPath("$.draft.number") { value(2) }
                jsonPath("$.draft.name") { value("CBC with DLC") }
            }
            saveDraft(admin, test, 2, cbc()).andExpect { status { isPreconditionFailed() } }
            saveDraft(admin, test, 3, cbc(name = "CBC with DLC", routine = 4)).andExpect { header { string("ETag", "\"4\"") } }
            review(pathologist, test, 4, "approve").andExpect {
                jsonPath("$.active.number") { value(2) }
                jsonPath("$.active.turnaroundHours.routine") { value(4) }
                jsonPath("$.versions[*].number") { value(contains(2, 1)) }
                jsonPath("$.versions[*].status") { value(contains("approved", "approved")) }
            }
            mvc.get("$TESTS/$test/versions/1") { with(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.name") { value("Complete blood count") }
                jsonPath("$.turnaroundHours.routine") { value(6) }
            }
            mvc.get("$TESTS/$test/versions/3") { with(admin) }.andExpect { status { isNotFound() } }
        }

        @Test
        @Verifies("REQ-CATL-004")
        fun `only the pathologist reviews, a rejection needs a reason, and a rejected draft is saved again first`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val pathologist = staff(lab, StandardRole.SIGNATORY)
            val test = create(admin, "CBC", cbc()).id()

            review(admin, test, 1, "approve").andExpect { status { isForbidden() } }
            review(pathologist, test, 1, "reject").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("CATALOG_REJECTION_REASON_REQUIRED") }
            }
            review(pathologist, test, 1, "reject", "Add the paediatric ranges").andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.draft.status") { value("rejected") }
                jsonPath("$.draft.reviewNote") { value("Add the paediatric ranges") }
                jsonPath("$.draft.rejectedBy") { exists() }
            }
            review(pathologist, test, 2, "approve").andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("CATALOG_TEST_DRAFT_REJECTED") }
            }
            saveDraft(pathologist, test, 2, cbc()).andExpect {
                jsonPath("$.draft.status") { value("draft") }
                jsonPath("$.draft.reviewNote") { doesNotExist() }
            }
            review(pathologist, test, 3, "approve").andExpect { jsonPath("$.active.number") { value(1) } }
            review(pathologist, test, 4, "approve").andExpect { status { isNotFound() } }
            audited(lab) shouldContainExactly
                listOf(
                    "catalog.test.created",
                    "catalog.test-version.rejected",
                    "catalog.test-version.drafted",
                    "catalog.test-version.approved",
                )
        }

        @Test
        @Verifies("REQ-CATL-004", "REQ-CATL-005")
        fun `an invalid version, a taken code and an unknown base test are refused, and a retry adds the test once`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val key = UUID.randomUUID()

            val first = create(admin, "CBC", cbc(), key).id()
            create(admin, "CBC", cbc(), key).andExpect {
                status { isCreated() }
                header { string("Idempotent-Replayed", "true") }
                jsonPath("$.id") { value(first) }
            }
            create(admin, "cbc", cbc()).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CATALOG_TEST_CODE_TAKEN") }
            }
            val overlapping = range("any", 0, null, 12.0, 17.0)
            create(admin, "HB2", cbc(parameters = listOf(hb(range("female", 0, null, 12.0, 15.5), overlapping), parameter("X", "NOPE", 1))))
                .andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("CATALOG_TEST_INVALID") }
                    jsonPath("$.errors[*].field") { value(contains("parameters[0].ranges[1]", "parameters[1].baseTest")) }
                    jsonPath("$.errors[*].code") { value(contains("Overlap", "Unknown")) }
                }
            mvc.get(TESTS) { with(admin) }.andExpect { jsonPath("$.items[*].code") { value(contains("CBC")) } }
        }

        @Test
        @Verifies("REQ-CATL-004")
        fun `staff see and change tests by role, a lab sees only its own, and the plan must include them`() {
            val lab = tenants.create()
            val test = create(staff(lab, StandardRole.LAB_ADMIN), "CBC", cbc()).id()
            val technologist = staff(lab, StandardRole.TECHNOLOGIST)

            mvc.get("$TESTS/$test") { with(technologist) }.andExpect {
                status { isOk() }
                header { string("ETag", "\"1\"") }
            }
            saveDraft(technologist, test, 1, cbc()).andExpect { status { isForbidden() } }
            mvc.get(TESTS) { with(staff(lab, StandardRole.FRONT_DESK)) }.andExpect { status { isForbidden() } }

            val other = tenants.create()
            mvc.get("$TESTS/$test") { with(staff(other, StandardRole.LAB_ADMIN)) }.andExpect { status { isNotFound() } }
            mvc.get(TESTS) { with(staff(other, StandardRole.LAB_ADMIN)) }.andExpect { jsonPath("$.items.length()") { value(0) } }

            val privacyKitOnly = tenants.create(plan = "comply")
            create(staff(privacyKitOnly, StandardRole.LAB_ADMIN), "CBC", cbc()).andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_FEATURE_NOT_INCLUDED") }
            }
        }

        @Test
        @Verifies("REQ-CATL-004")
        fun `the database refuses to change an approved version or a test's code`() {
            val lab = tenants.create()
            val test = create(staff(lab, StandardRole.LAB_ADMIN), "CBC", cbc()).id()
            review(staff(lab, StandardRole.SIGNATORY), test, 1, "approve").andExpect { status { isOk() } }

            shouldThrow<SQLException> {
                TestDatabase.executeAsOwner("update catalog.test_version set name = 'Changed' where test_id = '$test'")
            }.sqlState shouldBe CHECK_VIOLATION
            shouldThrow<SQLException> {
                TestDatabase.executeAsOwner("update catalog.test set code = 'CBC2' where id = '$test'")
            }.sqlState shouldBe CHECK_VIOLATION
            shouldThrow<SQLException> {
                TestDatabase.appConnection().use { it.createStatement().use { s -> s.executeUpdate("delete from catalog.test_version") } }
            }.sqlState shouldBe INSUFFICIENT_PRIVILEGE
        }

        @Test
        @Verifies("REQ-CATL-006")
        fun `every version names its department, and a draft saved before tests named one is saved with one before approval`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val pathologist = staff(lab, StandardRole.SIGNATORY)

            create(admin, "CBC", cbc() - "department").andExpect { status { isBadRequest() } }
            create(admin, "CBC", cbc() + ("department" to "radiology")).andExpect { status { isBadRequest() } }
            val test = create(admin, "CBC", cbc()).andExpect { jsonPath("$.draft.department") { value("haematology") } }.id()

            // A draft saved before tests named their department, as one from before this version holds.
            TestDatabase.executeAsOwner("update catalog.test_version set department = null where test_id = '$test'")
            mvc.get("$TESTS/$test") { with(admin) }.andExpect { jsonPath("$.draft.department") { doesNotExist() } }
            review(pathologist, test, 1, "approve").andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("CATALOG_TEST_DEPARTMENT_MISSING") }
            }
            saveDraft(admin, test, 1, cbc() + ("department" to "clinical_pathology")).andExpect { status { isOk() } }
            review(pathologist, test, 2, "approve").andExpect {
                status { isOk() }
                jsonPath("$.active.department") { value("clinical_pathology") }
            }
        }

        private fun staff(
            lab: TestTenant,
            role: StandardRole,
        ): RequestPostProcessor = signIn.asStaff(lab, tenants.addStaff(lab, role))

        private fun create(
            staff: RequestPostProcessor,
            code: String,
            version: Map<String, Any?>,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(TESTS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("code" to code, "version" to version))
            }

        private fun saveDraft(
            staff: RequestPostProcessor,
            test: String,
            expected: Int,
            version: Map<String, Any?>,
        ): ResultActionsDsl =
            mvc.put("$TESTS/$test/draft") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$expected\"")
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(version)
            }

        private fun review(
            staff: RequestPostProcessor,
            test: String,
            expected: Int,
            decision: String,
            note: String? = null,
            rangeGapsReason: String? = null,
        ): ResultActionsDsl =
            mvc.put("$TESTS/$test/draft/review") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$expected\"")
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf("decision" to decision, "note" to note, "rangeGapsReason" to rangeGapsReason).filterValues { it != null },
                    )
            }

        private fun ResultActionsDsl.id(): String = JsonPath.read(andReturn().response.contentAsString, "$.id")

        /** A CBC as the slice carries it: haemoglobin with ranges by sex, the leucocyte count, and a parameter without a unit. */
        private fun cbc(
            name: String = "Complete blood count",
            routine: Int = 6,
            parameters: List<Map<String, Any?>> =
                listOf(
                    hb(range("female", 0, null, 12.0, 15.5), range("male", 0, null, 13.0, 17.0)),
                    parameter("TLC", "TLC", 2, range("any", 0, null, 4.0, 11.0)),
                    parameter("ABO", "ABO", null),
                ),
        ): Map<String, Any?> =
            mapOf(
                "name" to name,
                "department" to "haematology",
                "method" to "Automated cell counter",
                "tube" to "edta",
                "turnaroundHours" to mapOf("routine" to routine, "urgent" to 2),
                "parameters" to parameters,
            )

        private fun hb(vararg ranges: Map<String, Any?>) = parameter("HB", "HB", 1, *ranges)

        private fun parameter(
            code: String,
            baseTest: String,
            decimals: Int?,
            vararg ranges: Map<String, Any?>,
        ): Map<String, Any?> =
            mapOf("code" to code, "name" to "Parameter $code", "baseTest" to baseTest, "decimals" to decimals, "ranges" to ranges.toList())
                .filterValues { it != null }

        private fun range(
            sex: String,
            from: Int,
            to: Int?,
            low: Double,
            high: Double,
        ): Map<String, Any?> =
            mapOf("sex" to sex, "ageFromDays" to from, "ageToDays" to to, "low" to low, "high" to high, "source" to "Kit insert")
                .filterValues { it != null }

        private fun audited(lab: TestTenant): List<String> =
            lab.asSystem {
                checkNotNull(
                    transactions.execute {
                        dsl
                            .select(AUDIT_EVENT.ACTION)
                            .from(AUDIT_EVENT)
                            .where(AUDIT_EVENT.ACTION.startsWith("catalog.test"))
                            .orderBy(AUDIT_EVENT.ID)
                            .fetch(AUDIT_EVENT.ACTION)
                    },
                ).filterNotNull()
            }

        private companion object {
            const val ADULT = 6_570
            const val TESTS = "/api/v1/catalog/tests"
            const val NAME_SUFFIX = 12
            const val CHECK_VIOLATION = "23514"
            const val INSUFFICIENT_PRIVILEGE = "42501"
        }
    }
