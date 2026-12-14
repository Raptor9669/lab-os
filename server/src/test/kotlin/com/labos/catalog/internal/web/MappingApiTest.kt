package com.labos.catalog.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import org.hamcrest.Matchers.contains
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

@IntegrationTest
internal class MappingApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
        private val json: JsonMapper,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        @Verifies("REQ-CATL-002")
        fun `importing a test list adds each test and suggests only exact name matches`() {
            val lab = tenants.create()

            importList(
                staff(lab, StandardRole.LAB_ADMIN),
                "HB01,HAEMOGLOBIN",
                "SUG1,Sugar",
                "LFT1,Liver function tests",
            ).andExpect {
                status { isOk() }
                jsonPath("$.added") { value(3) }
                jsonPath("$.suggested") { value(1) }
            }

            mvc.get(MAPPINGS) { with(staff(lab, StandardRole.TECHNOLOGIST)) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].labCode") { value(contains("HB01", "LFT1", "SUG1")) }
                jsonPath("$.items[0].status") { value("proposed") }
                jsonPath("$.items[0].suggested") { value(true) }
                jsonPath("$.items[0].baseTest.loinc") { value("718-7") }
                jsonPath("$.items[1].status") { value("unmapped") }
                jsonPath("$.counts.proposed") { value(1) }
                jsonPath("$.counts.unmapped") { value(2) }
            }
        }

        @Test
        @Verifies("REQ-CATL-002")
        fun `importing again keeps mappings, sends renamed tests back to review, and a retry adds nothing`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            importList(admin, "HB01,Haemoglobin", "TSH1,TSH")
            approve(lab, mapping(lab, "HB01"))
            val key = UUID.randomUUID()

            repeat(2) {
                importList(admin, "HB01,Haemoglobin (Hb)", "TSH1,TSH", "ABO1,Blood group", key = key).andExpect {
                    jsonPath("$.added") { value(1) }
                    jsonPath("$.renamed") { value(1) }
                    jsonPath("$.unchanged") { value(1) }
                }
            }

            mvc.get("$MAPPINGS?status=proposed") { with(admin) }.andExpect {
                jsonPath("$.items[*].labCode") { value(contains("ABO1", "HB01", "TSH1")) }
                jsonPath("$.counts.approved") { value(0) }
            }
        }

        @Test
        @Verifies("REQ-CATL-002")
        fun `a test list with a bad row changes nothing and names the rows`() {
            val lab = tenants.create()

            importList(staff(lab, StandardRole.LAB_ADMIN), "HB01,Haemoglobin", ",Glucose", "HB01,Hb").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("CATALOG_TEST_LIST_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("rows[3].code", "rows[4].code")) }
                jsonPath("$.errors[*].code") { value(contains("Size", "Duplicate")) }
            }
            mvc.get(MAPPINGS) { with(staff(lab, StandardRole.LAB_ADMIN)) }.andExpect { jsonPath("$.items.length()") { value(0) } }
        }

        @Test
        @Verifies("REQ-CATL-003")
        fun `an admin proposes, only the pathologist approves or rejects, and every decision is audited`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val pathologist = staff(lab, StandardRole.SIGNATORY)
            importList(admin, "FBS1,Glucose F")
            val unmapped = mapping(lab, "FBS1")

            val proposed = propose(admin, unmapped, "GLU-F").andExpect { status { isOk() } }.version()
            review(admin, unmapped.copy(version = proposed), "approve").andExpect { status { isForbidden() } }
            review(pathologist, unmapped.copy(version = proposed), "reject").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("CATALOG_REJECTION_REASON_REQUIRED") }
            }
            val rejected = review(pathologist, unmapped.copy(version = proposed), "reject", "Fasting needs its own code").version()
            val reproposed = propose(pathologist, unmapped.copy(version = rejected), "GLU-F").version()
            review(pathologist, unmapped.copy(version = reproposed), "approve", "Checked against the method").andExpect {
                status { isOk() }
                header { string("ETag", "\"${reproposed + 1}\"") }
                jsonPath("$.status") { value("approved") }
                jsonPath("$.baseTest.code") { value("GLU-F") }
                jsonPath("$.reviewNote") { value("Checked against the method") }
            }

            audited(lab) shouldContainExactly
                listOf(
                    "catalog.test-list.imported",
                    "catalog.test-mapping.proposed",
                    "catalog.test-mapping.rejected",
                    "catalog.test-mapping.proposed",
                    "catalog.test-mapping.approved",
                )
        }

        @Test
        @Verifies("REQ-CATL-003")
        fun `a stale copy, an unknown base test and a review of no proposal are refused`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            importList(admin, "X1,Something local")
            val unmapped = mapping(lab, "X1")

            propose(admin, unmapped, "NOPE").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CATALOG_BASE_TEST_UNKNOWN") }
            }
            review(staff(lab, StandardRole.SIGNATORY), unmapped, "approve").andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("CATALOG_MAPPING_NOT_PROPOSED") }
            }
            propose(admin, unmapped, baseTest = null).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("proposed") }
                jsonPath("$.baseTest") { doesNotExist() }
            }
            propose(admin, unmapped, "HB").andExpect {
                status { isPreconditionFailed() }
                jsonPath("$.code") { value("PLATFORM_STALE_VERSION") }
            }
        }

        @Test
        @Verifies("REQ-CATL-003")
        fun `staff see the mapping tool by role, and a lab sees only its own mappings`() {
            val lab = tenants.create()
            importList(staff(lab, StandardRole.LAB_ADMIN), "HB01,Haemoglobin")
            val technologist = staff(lab, StandardRole.TECHNOLOGIST)

            importList(technologist, "TSH1,TSH").andExpect { status { isForbidden() } }
            propose(technologist, mapping(lab, "HB01"), "HB").andExpect { status { isForbidden() } }
            mvc.get(MAPPINGS) { with(staff(lab, StandardRole.FRONT_DESK)) }.andExpect { status { isForbidden() } }

            val otherLab = tenants.create()
            mvc.get(MAPPINGS) { with(staff(otherLab, StandardRole.LAB_ADMIN)) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            propose(staff(otherLab, StandardRole.LAB_ADMIN), mapping(lab, "HB01"), "HB").andExpect { status { isNotFound() } }
        }

        @Test
        @Verifies("REQ-CATL-002")
        fun `the mapping tool pages by code, and searches the base catalogue by name, synonym or code`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            importList(admin, "A1,One", "B1,Two", "C1,Three")

            val first = mvc.get("$MAPPINGS?limit=2") { with(admin) }.andExpect { jsonPath("$.items.length()") { value(2) } }.andReturn()
            val cursor = JsonPath.read<String>(first.response.contentAsString, "$.nextCursor")
            mvc.get("$MAPPINGS?limit=2&cursor=$cursor") { with(admin) }.andExpect {
                jsonPath("$.items[*].labCode") { value(contains("C1")) }
                jsonPath("$.nextCursor") { doesNotExist() }
            }
            mvc.get("$MAPPINGS?cursor=@@") { with(admin) }.andExpect { jsonPath("$.code") { value("CATALOG_CURSOR_INVALID") } }

            mvc.get("$BASE_TESTS?query=wbc count") { with(admin) }.andExpect { jsonPath("$.items[*].code") { value(contains("TLC")) } }
            mvc.get("$BASE_TESTS?query=3016-3") { with(admin) }.andExpect { jsonPath("$.items[*].code") { value(contains("TSH")) } }
            mvc.get("$BASE_TESTS?query=glucose") { with(admin) }.andExpect {
                jsonPath("$.items[*].code") { value(contains("GLU-F", "GLU-R")) }
                jsonPath("$.items[0].unit") { value("mg/dL") }
            }
            mvc.get("$BASE_TESTS?query=100%25") { with(admin) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$BASE_TESTS?query=%20%20") { with(admin) }.andExpect { jsonPath("$.items.length()") { value(0) } }
        }

        @Test
        @Verifies("REQ-CATL-002")
        fun `a lab whose plan leaves out the catalogue can't use the mapping tool`() {
            val privacyKitOnly = tenants.create(plan = "comply")

            importList(staff(privacyKitOnly, StandardRole.LAB_ADMIN), "HB01,Haemoglobin").andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_FEATURE_NOT_INCLUDED") }
            }
        }

        private data class MappingRef(
            val id: String,
            val version: Int,
        )

        private fun staff(
            lab: TestTenant,
            role: StandardRole,
        ): RequestPostProcessor = signIn.asStaff(lab, tenants.addStaff(lab, role))

        /** Imports a test list of these `code,name` rows. */
        private fun importList(
            staff: RequestPostProcessor,
            vararg rows: String,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(IMPORTS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("csv" to (listOf("code,name") + rows).joinToString("\n")))
            }

        private fun mapping(
            lab: TestTenant,
            labCode: String,
        ): MappingRef {
            val body = mvc.get(MAPPINGS) { with(staff(lab, StandardRole.LAB_ADMIN)) }.andReturn().response.contentAsString
            val id = JsonPath.read<List<String>>(body, "$.items[?(@.labCode == '$labCode')].id").single()
            val version = JsonPath.read<List<Int>>(body, "$.items[?(@.labCode == '$labCode')].version").single()
            return MappingRef(id, version)
        }

        private fun propose(
            staff: RequestPostProcessor,
            mapping: MappingRef,
            baseTest: String?,
        ): ResultActionsDsl =
            mvc.put("$MAPPINGS/${mapping.id}/proposal") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"${mapping.version}\"")
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("baseTestCode" to baseTest).filterValues { it != null })
            }

        private fun review(
            staff: RequestPostProcessor,
            mapping: MappingRef,
            decision: String,
            note: String? = null,
        ): ResultActionsDsl =
            mvc.put("$MAPPINGS/${mapping.id}/review") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"${mapping.version}\"")
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("decision" to decision, "note" to note).filterValues { it != null })
            }

        /** Approves a mapping that is already proposed, as the pathologist. */
        private fun approve(
            lab: TestTenant,
            mapping: MappingRef,
        ) {
            review(staff(lab, StandardRole.SIGNATORY), mapping, "approve").andExpect { status { isOk() } }
        }

        private fun ResultActionsDsl.version(): Int = JsonPath.read(andReturn().response.contentAsString, "$.version")

        private fun audited(lab: TestTenant): List<String> =
            lab.asSystem {
                checkNotNull(
                    transactions.execute {
                        dsl
                            .select(AUDIT_EVENT.ACTION)
                            .from(AUDIT_EVENT)
                            .where(AUDIT_EVENT.ACTION.startsWith("catalog."))
                            .orderBy(AUDIT_EVENT.ID)
                            .fetch(AUDIT_EVENT.ACTION)
                    },
                ).filterNotNull()
            }

        private companion object {
            const val BASE_TESTS = "/api/v1/catalog/base-tests"
            const val IMPORTS = "/api/v1/catalog/test-list-imports"
            const val MAPPINGS = "/api/v1/catalog/test-mappings"
        }
    }
