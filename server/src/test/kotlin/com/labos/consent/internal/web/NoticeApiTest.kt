package com.labos.consent.internal.web

import com.jayway.jsonpath.JsonPath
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
import org.hamcrest.Matchers.matchesPattern
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.json.JsonCompareMode
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.sql.SQLException
import java.util.UUID

@IntegrationTest
internal class NoticeApiTest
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
        @Verifies("REQ-CONS-002")
        fun `the lab admin previews and publishes the notice, and every member of staff sees it as published`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val desk = staff(lab, StandardRole.FRONT_DESK)

            mvc.get(TEMPLATES) { with(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].template") { value(contains("patient")) }
                jsonPath("$.items[0].version") { value(2) }
                jsonPath("$.items[0].languages") { value(contains("en", "hi")) }
                jsonPath("$.items[0].purposes") {
                    value(contains("testing-and-reporting", "report-by-sms", "reminders", "report-by-whatsapp", "report-by-email"))
                }
            }
            mvc.get(NOTICE) { with(desk) }.andExpect {
                status { isOk() }
                header { string("ETag", "\"0\"") }
                jsonPath("$.version") { value(0) }
                jsonPath("$.versions.length()") { value(0) }
            }
            mvc.post("$TEMPLATES/patient/versions/2/preview") { sendJson(admin, DETAILS) }.andExpect {
                status { isOk() }
                jsonPath("$.texts[*].language") { value(contains("en", "hi")) }
                jsonPath("$.texts[0].introduction[0]") {
                    value("Demo Diagnostics, 12 Fixture Road, Pune, uses your personal data as this notice describes.")
                }
                jsonPath("$.texts[1].sections[0].paragraphs[0]") {
                    value("privacy@demo.example पर लिखें या +91 20 5550 0100 पर फ़ोन करें।")
                }
            }

            val published =
                publish(admin, ifMatch = 0).andExpect {
                    status { isCreated() }
                    header { string("Location", "/api/v1/consent/notices/patient/versions/1") }
                    header { string("ETag", "\"1\"") }
                    jsonPath("$.number") { value(1) }
                    jsonPath("$.templateVersion") { value(2) }
                    jsonPath("$.approval.approvedBy") { value("Nobody: test text") }
                    jsonPath("$.details.fiduciaryName") { value("Demo Diagnostics") }
                    jsonPath("$.texts[2]") { doesNotExist() }
                    jsonPath("$.texts[0].purposes[*].code") {
                        value(contains("testing-and-reporting", "report-by-sms", "reminders", "report-by-whatsapp", "report-by-email"))
                    }
                    jsonPath("$.contentHash") { value(matchesPattern("^[0-9a-f]{64}$")) }
                }.andReturn().response.contentAsString

            mvc.get(NOTICE) { with(desk) }.andExpect {
                header { string("ETag", "\"1\"") }
                jsonPath("$.version") { value(1) }
                jsonPath("$.versions[*].number") { value(contains(1)) }
            }
            mvc.get("$NOTICE/versions/1") { with(desk) }.andExpect {
                status { isOk() }
                content { json(published, JsonCompareMode.STRICT) }
            }
            audited(lab) shouldContainExactly listOf("consent.notice.published")
            auditedHash(lab) shouldBe JsonPath.read(published, "$.contentHash")
        }

        @Test
        @Verifies("REQ-CONS-002")
        fun `publishing again adds the next version, and a published version never changes`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            publish(admin, ifMatch = 0)

            publish(admin, ifMatch = 1, details = DETAILS + ("contactPhone" to "+91 20 5550 0199")).andExpect {
                status { isCreated() }
                jsonPath("$.number") { value(2) }
            }

            mvc.get(NOTICE) { with(admin) }.andExpect { jsonPath("$.versions[*].number") { value(contains(2, 1)) } }
            mvc.get("$NOTICE/versions/1") { with(admin) }.andExpect { jsonPath("$.details.contactPhone") { value("+91 20 5550 0100") } }
            shouldThrow<SQLException> {
                TestDatabase.appConnection().use { connection ->
                    connection.createStatement().use { it.executeUpdate("update consent.notice_version set contact_phone = '000000'") }
                }
            }.sqlState shouldBe INSUFFICIENT_PRIVILEGE
            // Even the schema's owner can't store text that doesn't match its hash.
            shouldThrow<SQLException> {
                TestDatabase.executeAsOwner("update consent.notice_version set content = '[]' where tenant_id = '${lab.tenantId}'")
            }.sqlState shouldBe CHECK_VIOLATION
        }

        @Test
        @Verifies("REQ-CONS-002")
        fun `a stale copy, a superseded template and bad details are refused, and a retry publishes once`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val key = UUID.randomUUID()

            repeat(2) { publish(admin, ifMatch = 0, key = key).andExpect { jsonPath("$.number") { value(1) } } }
            publish(admin, ifMatch = 0).andExpect {
                status { isPreconditionFailed() }
                jsonPath("$.code") { value("PLATFORM_STALE_VERSION") }
            }
            publish(admin, ifMatch = 1, templateVersion = 1).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_NOTICE_TEMPLATE_SUPERSEDED") }
            }
            mvc.post("$TEMPLATES/patient/versions/1/preview") { sendJson(admin, DETAILS) }.andExpect { status { isUnprocessableContent() } }
            mvc.post("$TEMPLATES/staff/versions/1/preview") { sendJson(admin, DETAILS) }.andExpect { status { isNotFound() } }
            publish(
                admin,
                ifMatch = 1,
                details = DETAILS + mapOf("fiduciaryName" to "   ", "contactEmail" to "privacy at demo"),
            ).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("CONSENT_NOTICE_DETAILS_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("fiduciaryName", "contactEmail")) }
            }

            mvc.get(NOTICE) { with(admin) }.andExpect { jsonPath("$.versions[*].number") { value(contains(1)) } }
            audited(lab) shouldContainExactly listOf("consent.notice.published")
        }

        @Test
        @Verifies("REQ-CONS-002")
        fun `only the lab admin publishes, and a lab sees only its own notice`() {
            val lab = tenants.create()
            val desk = staff(lab, StandardRole.FRONT_DESK)
            publish(staff(lab, StandardRole.LAB_ADMIN), ifMatch = 0)

            mvc.get(TEMPLATES) { with(desk) }.andExpect { status { isForbidden() } }
            mvc.post("$TEMPLATES/patient/versions/2/preview") { sendJson(desk, DETAILS) }.andExpect { status { isForbidden() } }
            publish(desk, ifMatch = 1).andExpect { status { isForbidden() } }

            val otherLab = tenants.create()
            val otherDesk = staff(otherLab, StandardRole.FRONT_DESK)
            mvc.get(NOTICE) { with(otherDesk) }.andExpect { jsonPath("$.versions.length()") { value(0) } }
            mvc.get("$NOTICE/versions/1") { with(otherDesk) }.andExpect { status { isNotFound() } }
            mvc.get("$NOTICES/staff") { with(otherDesk) }.andExpect { status { isNotFound() } }
        }

        private fun staff(
            lab: TestTenant,
            role: StandardRole,
        ): RequestPostProcessor = signIn.asStaff(lab, tenants.addStaff(lab, role))

        /** Publishes the lab's patient notice as [staff], based on version [ifMatch]. */
        private fun publish(
            staff: RequestPostProcessor,
            ifMatch: Int,
            templateVersion: Int = 2,
            details: Map<String, String> = DETAILS,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post("$NOTICE/versions") {
                sendJson(staff, mapOf("templateVersion" to templateVersion, "details" to details))
                header("Idempotency-Key", key)
                header("If-Match", "\"$ifMatch\"")
            }

        private fun MockHttpServletRequestDsl.sendJson(
            staff: RequestPostProcessor,
            body: Any,
        ) {
            with(staff)
            with(csrfToken())
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }

        private fun audited(lab: TestTenant): List<String> = auditEvents(lab).map { it.first }

        /** The content hash the last notice publication recorded. */
        private fun auditedHash(lab: TestTenant): String = JsonPath.read(auditEvents(lab).last().second, "$.contentHash")

        private fun auditEvents(lab: TestTenant): List<Pair<String, String>> =
            lab.asSystem {
                checkNotNull(
                    transactions.execute {
                        dsl
                            .select(AUDIT_EVENT.ACTION, AUDIT_EVENT.DETAIL)
                            .from(AUDIT_EVENT)
                            .where(AUDIT_EVENT.ACTION.startsWith("consent."))
                            .orderBy(AUDIT_EVENT.ID)
                            .fetch { (action, detail) -> action to detail.data() }
                    },
                )
            }

        private companion object {
            const val TEMPLATES = "/api/v1/consent/notice-templates"
            const val NOTICES = "/api/v1/consent/notices"
            const val NOTICE = "$NOTICES/patient"
            const val INSUFFICIENT_PRIVILEGE = "42501"
            const val CHECK_VIOLATION = "23514"
            val DETAILS =
                mapOf(
                    "fiduciaryName" to "Demo Diagnostics",
                    "fiduciaryAddress" to "12 Fixture Road, Pune",
                    "contactEmail" to "privacy@demo.example",
                    "contactPhone" to "+91 20 5550 0100",
                )
        }
    }
