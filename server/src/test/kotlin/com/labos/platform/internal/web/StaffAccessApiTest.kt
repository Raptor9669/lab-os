package com.labos.platform.internal.web

import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.platform.UserDeactivated
import com.labos.platform.internal.app.StaffSessions
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.platform.internal.db.jooq.Tables.ROLE_GRANT
import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestStaffMember
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate

/** The lab admin changes what a staff member may do, and ends it when they leave (guide §8.4, §22.3). */
@IntegrationTest
@RecordApplicationEvents
internal class StaffAccessApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val signIn: TestSignIn,
        private val tenants: TestTenants,
        private val sessions: StaffSessions,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-PLAT-018")
        fun `the lab admin changes a staff member's roles, and a role taken away is revoked, never deleted`() {
            val lab = tenants.create()
            val member = tenants.addStaff(lab, StandardRole.FRONT_DESK)

            changeRoles(lab, member, """[{"role": "technologist"}, {"role": "signatory", "siteId": "${lab.siteId}"}]""", version = 1)
                .andExpect {
                    status { isOk() }
                    header { string("ETag", "\"2\"") }
                    jsonPath("$.version") { value(2) }
                    jsonPath("$.roles[*].role") { value(org.hamcrest.Matchers.containsInAnyOrder("technologist", "signatory")) }
                }

            val grants =
                read(lab) {
                    dsl
                        .select(ROLE_GRANT.ROLE, ROLE_GRANT.REVOKED_AT, ROLE_GRANT.REVOKED_BY)
                        .from(ROLE_GRANT)
                        .where(ROLE_GRANT.USER_ID.eq(member.userId.value))
                        .fetch()
                }
            grants.map { it.value1() } shouldContainExactlyInAnyOrder listOf("front_desk", "technologist", "signatory")
            grants.single { it.value1() == "front_desk" }.let { frontDesk ->
                frontDesk.value2().shouldNotBeNull()
                frontDesk.value3() shouldBe lab.adminUserId.value
            }
            auditActions(lab) shouldContainAll listOf("platform.role.revoked", "platform.role.granted")
        }

        @Test
        @Verifies("REQ-PLAT-018")
        fun `a change against a version that has moved on is refused`() {
            val lab = tenants.create()
            val member = tenants.addStaff(lab, StandardRole.FRONT_DESK)
            changeRoles(lab, member, """[{"role": "technologist"}]""", version = 1).andExpect { status { isOk() } }

            changeRoles(lab, member, """[{"role": "accounts"}]""", version = 1).andExpect {
                status { isPreconditionFailed() }
                jsonPath("$.code") { value("PLATFORM_STALE_VERSION") }
            }
        }

        @Test
        @Verifies("REQ-PLAT-034")
        fun `the lab admin corrects a staff member's name, against the version they loaded`() {
            val lab = tenants.create()
            val member = tenants.addStaff(lab, StandardRole.FRONT_DESK)

            rename(lab, member, "  Corrected Tester ", version = 1).andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.displayName") { value("Corrected Tester") }
            }
            rename(lab, member, "Corrected Tester", version = 2).andExpect { header { string("ETag", "\"2\"") } }
            rename(lab, member, "Someone Else", version = 1).andExpect { status { isPreconditionFailed() } }
            rename(lab, member, " ", version = 2).andExpect { status { isBadRequest() } }
            rename(lab, member, "Themselves", version = 2, by = member).andExpect { status { isForbidden() } }
            auditActions(lab).count { it == "platform.user.renamed" } shouldBe 1
        }

        private fun rename(
            lab: TestTenant,
            member: TestStaffMember,
            name: String,
            version: Int,
            by: TestStaffMember = TestStaffMember(lab.adminUserId, lab.adminSubject),
        ): ResultActionsDsl =
            mvc.put("/api/v1/platform/staff/${member.userId}/name") {
                with(signIn.asStaff(lab, by))
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = """{"displayName": "$name"}"""
            }

        @Test
        @Verifies("REQ-PLAT-018")
        fun `the lab keeps at least one active lab admin, who is for every site`() {
            val lab = tenants.create()
            val admin = TestStaffMember(lab.adminUserId, lab.adminSubject)

            changeRoles(lab, admin, """[{"role": "front_desk"}]""", version = 1).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_LAST_LAB_ADMIN") }
            }
            changeRoles(lab, admin, """[{"role": "lab_admin", "siteId": "${lab.siteId}"}]""", version = 1).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_LAB_ADMIN_FOR_ONE_SITE") }
            }

            tenants.addStaff(lab, StandardRole.LAB_ADMIN)
            changeRoles(lab, admin, """[{"role": "front_desk"}]""", version = 1).andExpect { status { isOk() } }
        }

        @Test
        @Verifies("REQ-PLAT-019")
        fun `a deactivated staff member holds no permission from their next request, and can't sign in`() {
            val lab = tenants.create()
            val member = tenants.addStaff(lab, StandardRole.TECHNOLOGIST)
            val session = signIn.signedIn(signIn.identity(member.subject, lab.slug))
            mvc.get(SITES) { with(session) }.andExpect { status { isOk() } }

            changeStatus(lab, member, "deactivated", version = 1).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("deactivated") }
                jsonPath("$.roles[0].role") { value("technologist") }
            }

            mvc.get(SITES) { with(session) }.andExpect { status { isForbidden() } }
            sessions.signIn(member.subject, listOf(lab.slug)).shouldBeNull()
            events.stream(UserDeactivated::class.java).filter { it.userId == member.userId }.toList() shouldHaveSize 1
            auditActions(lab) shouldContainAll listOf("platform.user.deactivated")
        }

        @Test
        @Verifies("REQ-PLAT-019")
        fun `reactivating restores the roles the account kept`() {
            val lab = tenants.create()
            val member = tenants.addStaff(lab, StandardRole.TECHNOLOGIST)
            changeStatus(lab, member, "deactivated", version = 1).andExpect { status { isOk() } }

            changeStatus(lab, member, "active", version = 2).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("active") }
                jsonPath("$.roles[0].role") { value("technologist") }
            }

            mvc.get(SITES) { with(signIn.asStaff(lab, member)) }.andExpect { status { isOk() } }
            auditActions(lab) shouldContainAll listOf("platform.user.reactivated")
        }

        @Test
        @Verifies("REQ-PLAT-019")
        fun `nobody deactivates their own account`() {
            val lab = tenants.create()

            changeStatus(lab, TestStaffMember(lab.adminUserId, lab.adminSubject), "deactivated", version = 1).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_SELF_DEACTIVATION") }
            }
        }

        @Test
        @Verifies("REQ-PLAT-019")
        fun `reactivating counts towards the plan's limit on users`() {
            // This plan allows three users: the lab admin and two more.
            val lab = tenants.create(plan = "solo")
            val leaver = tenants.addStaff(lab, StandardRole.FRONT_DESK)
            tenants.addStaff(lab, StandardRole.TECHNOLOGIST)
            changeStatus(lab, leaver, "deactivated", version = 1).andExpect { status { isOk() } }
            tenants.addStaff(lab, StandardRole.ACCOUNTS)

            changeStatus(lab, leaver, "active", version = 2).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_PLAN_LIMIT_REACHED") }
            }
        }

        @Test
        @Verifies("REQ-PLAT-018")
        fun `only the lab admin changes staff`() {
            val lab = tenants.create()
            val member = tenants.addStaff(lab, StandardRole.FRONT_DESK)
            val desk = signIn.asStaff(lab, member)

            changeRoles(lab, member, """[{"role": "lab_admin"}]""", version = 1, actor = desk).andExpect { status { isForbidden() } }
            changeStatus(lab, member, "deactivated", version = 1, actor = desk).andExpect { status { isForbidden() } }
        }

        private fun changeRoles(
            lab: TestTenant,
            member: TestStaffMember,
            roles: String,
            version: Int,
            actor: RequestPostProcessor = signIn.asAdmin(lab),
        ): ResultActionsDsl = change(member, "roles", """{"roles": $roles}""", version, actor)

        private fun changeStatus(
            lab: TestTenant,
            member: TestStaffMember,
            status: String,
            version: Int,
            actor: RequestPostProcessor = signIn.asAdmin(lab),
        ): ResultActionsDsl = change(member, "status", """{"status": "$status"}""", version, actor)

        private fun change(
            member: TestStaffMember,
            what: String,
            body: String,
            version: Int,
            actor: RequestPostProcessor,
        ): ResultActionsDsl =
            mvc.put("$STAFF/${member.userId}/$what") {
                with(actor)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = body
            }

        private fun auditActions(lab: TestTenant): List<String> =
            read(lab) {
                dsl.select(AUDIT_EVENT.ACTION).from(AUDIT_EVENT).where(AUDIT_EVENT.PURPOSE.eq("statutory")).fetch(AUDIT_EVENT.ACTION)
            }

        private fun <T : Any> read(
            lab: TestTenant,
            block: () -> T,
        ): T = TenantContext.runAs(lab.tenantId) { checkNotNull(transactions.execute { block() }) }

        private companion object {
            const val STAFF = "/api/v1/platform/staff"
            const val SITES = "/api/v1/platform/sites"
        }
    }
