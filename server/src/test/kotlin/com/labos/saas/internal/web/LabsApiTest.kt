package com.labos.saas.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.platform.todayInIst
import com.labos.test.InMemoryStaffDirectory
import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestTenants
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** Our own team sets labs up and moves them between plans, from the ops console (ADR-035). */
@IntegrationTest
@Verifies("REQ-SAAS-006")
internal class LabsApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val signIn: TestSignIn,
        private val tenants: TestTenants,
        private val directory: InMemoryStaffDirectory,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
        private val clock: Clock,
    ) {
        @Test
        fun `an operator sets up a lab with its first site, its lab admin and its plan`() {
            val lab = newLab()

            val response =
                setUp(lab)
                    .andExpect {
                        status { isCreated() }
                        header { string("Location", org.hamcrest.Matchers.startsWith("/ops/v1/saas/labs/")) }
                        jsonPath("$.slug") { value(lab.slug) }
                        jsonPath("$.status") { value("active") }
                        jsonPath("$.plan.plan") { value("comply") }
                        jsonPath("$.plan.renewsOn") { value(lab.renewsOn.toString()) }
                    }.andReturn()
                    .response.contentAsString

            val adminSubject = checkNotNull(directory.subjectOf(lab.adminEmail)) { "The lab admin has no Keycloak account" }
            directory.isMember(lab.slug, adminSubject) shouldBe true
            signIn.identity(adminSubject, lab.slug).memberships.single().tenantId shouldBe TenantId(UUID.fromString(idOf(response)))
        }

        @Test
        fun `the same request sent again sets the lab up once`() {
            val lab = newLab()
            val key = UUID.randomUUID()

            val first = idOf(setUp(lab, key).andExpect { status { isCreated() } }.andReturn().response.contentAsString)
            val again =
                setUp(lab, key)
                    .andExpect {
                        status { isCreated() }
                        header { string("Idempotent-Replayed", "true") }
                    }.andReturn()
                    .response.contentAsString

            idOf(again) shouldBe first
            setUp(lab).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_TENANT_SLUG_TAKEN") }
            }
        }

        @Test
        fun `a slug another lab has is refused before Keycloak hears of the new admin`() {
            val taken = tenants.create().slug
            val lab = newLab(slug = taken)

            setUp(lab).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_TENANT_SLUG_TAKEN") }
            }

            directory.subjectOf(lab.adminEmail).shouldBeNull()
        }

        @Test
        fun `an unknown plan or a renewal date that isn't in the future sets nothing up`() {
            val unknownPlan = newLab(plan = "no-such-plan")
            val renewsToday = newLab(renewsOn = clock.todayInIst())

            setUp(unknownPlan).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("SAAS_PLAN_UNKNOWN") }
            }
            setUp(renewsToday).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("SAAS_RENEWAL_NOT_IN_FUTURE") }
            }

            directory.hasOrganization(unknownPlan.slug) shouldBe false
            directory.hasOrganization(renewsToday.slug) shouldBe false
        }

        @Test
        fun `the labs are listed in slug order, a page at a time, each with its plan`() {
            val prefix = "list-${UUID.randomUUID().toString().take(PREFIX_LENGTH)}"
            listOf("b", "a", "c").forEach { setUp(newLab(slug = "$prefix-$it")).andExpect { status { isCreated() } } }

            val first = list(cursor = "$prefix-", limit = 2)
            JsonPath.read<List<String>>(first, "$.items[*].slug") shouldBe listOf("$prefix-a", "$prefix-b")
            JsonPath.read<List<String>>(first, "$.items[*].plan.plan") shouldBe listOf("comply", "comply")
            val cursor = JsonPath.read<String>(first, "$.nextCursor")

            val second = list(cursor = cursor, limit = 2)
            JsonPath.read<List<String>>(second, "$.items[*].slug").first() shouldBe "$prefix-c"
        }

        @Test
        fun `a lab moves to a higher tier at once, and to a lower one at renewal`() {
            val labId = idOf(setUp(newLab()).andReturn().response.contentAsString)

            changePlan(labId, "solo").andExpect {
                status { isOk() }
                jsonPath("$.plan.plan") { value("solo") }
                jsonPath("$.plan.next") { doesNotExist() }
            }
            changePlan(labId, "comply").andExpect {
                status { isOk() }
                jsonPath("$.plan.plan") { value("solo") }
                jsonPath("$.plan.next.plan") { value("comply") }
            }
            changePlan(labId, "no-such-plan").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("SAAS_PLAN_UNKNOWN") }
            }
            mvc.get("$LABS/${UUID.randomUUID()}") { with(signIn.asOperator()) }.andExpect { status { isNotFound() } }
        }

        @Test
        @Verifies("REQ-SAAS-012")
        fun `an operator records a lab's renewal, which moves the end of its term on`() {
            val lab = newLab()
            val labId = idOf(setUp(lab).andReturn().response.contentAsString)
            val next = lab.renewsOn.plusYears(1)

            renew(labId, lab.renewsOn.toString()).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("SAAS_RENEWAL_NOT_LATER") }
            }
            renew(labId, next.toString()).andExpect {
                status { isOk() }
                jsonPath("$.plan.renewsOn") { value(next.toString()) }
                jsonPath("$.plan.next") { doesNotExist() }
            }
            mvc.put("$LABS/$labId/renewal") {
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = """{"renewsOn": "$next"}"""
            }.andExpect { status { isUnauthorized() } }
        }

        @Test
        fun `the plans on offer are the latest version of each, lowest tier first`() {
            val plans = mvc.get(PLANS) { with(signIn.asOperator()) }.andExpect { status { isOk() } }.andReturn().response.contentAsString

            val tiers = JsonPath.read<List<Int>>(plans, "$.items[*].tier")
            tiers shouldBe tiers.sorted()
            JsonPath.read<List<String>>(plans, "$.items[*].plan") shouldContainAll listOf("comply", "solo")
        }

        @Test
        @Verifies("REQ-PLAT-016")
        fun `what an operator changes in a lab is in that lab's audit trail, under them`() {
            val operatorId = UUID.randomUUID()

            val labId = idOf(setUp(newLab(), operatorId = operatorId).andReturn().response.contentAsString)

            val events =
                TenantContext.runAs(TenantId(UUID.fromString(labId))) {
                    transactions.execute {
                        dsl
                            .select(AUDIT_EVENT.ACTION, AUDIT_EVENT.ACTOR_TYPE, AUDIT_EVENT.ACTOR_ID)
                            .from(AUDIT_EVENT)
                            .orderBy(AUDIT_EVENT.ID)
                            .fetch()
                    }
                }
            checkNotNull(events).map { it.value1() } shouldContainAll listOf("platform.tenant.provisioned", "saas.subscription.started")
            events.forEach { event ->
                event.value2() shouldBe "operator"
                event.value3() shouldBe operatorId
            }
        }

        @Test
        fun `staff never reach the ops API, not even a lab admin`() {
            val admin = signIn.asAdmin(tenants.create())

            mvc
                .get(LABS) {
                    with(admin)
                    with(signIn.onOpsHost())
                }.andExpect { status { isForbidden() } }
            mvc.get(LABS) { with(admin) }.andExpect { status { isForbidden() } }
        }

        private data class NewLab(
            val slug: String,
            val adminEmail: String,
            val plan: String,
            val renewsOn: LocalDate,
        )

        private fun newLab(
            slug: String = "lab-${UUID.randomUUID().toString().take(PREFIX_LENGTH)}",
            plan: String = "comply",
            renewsOn: LocalDate = clock.todayInIst().plusYears(1),
        ) = NewLab(slug, "admin-${UUID.randomUUID()}@labs.example", plan, renewsOn)

        private fun setUp(
            lab: NewLab,
            key: UUID = UUID.randomUUID(),
            operatorId: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(LABS) {
                with(signIn.asOperator(operatorId))
                with(csrfToken())
                header("Idempotency-Key", key.toString())
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    {
                      "slug": "${lab.slug}",
                      "legalName": "Invented Diagnostics Private Limited",
                      "displayName": "Invented Diagnostics",
                      "site": { "code": "MAIN", "name": "Invented Diagnostics, Main Road", "stateCode": "IN-MH", "pincode": "411001" },
                      "admin": { "displayName": "Asha Admin", "email": "${lab.adminEmail}" },
                      "plan": "${lab.plan}",
                      "renewsOn": "${lab.renewsOn}"
                    }
                    """.trimIndent()
            }

        private fun renew(
            labId: String,
            renewsOn: String,
        ): ResultActionsDsl =
            mvc.put("$LABS/$labId/renewal") {
                with(signIn.asOperator())
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = """{"renewsOn": "$renewsOn"}"""
            }

        private fun changePlan(
            labId: String,
            plan: String,
        ): ResultActionsDsl =
            mvc.put("$LABS/$labId/plan") {
                with(signIn.asOperator())
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = """{"plan": "$plan"}"""
            }

        private fun list(
            cursor: String,
            limit: Int,
        ): String =
            mvc
                .get(LABS) {
                    with(signIn.asOperator())
                    param("cursor", cursor)
                    param("limit", limit.toString())
                }.andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString

        private fun idOf(lab: String): String = JsonPath.read<String>(lab, "$.id").also { it shouldNotBe null }

        private companion object {
            const val LABS = "/ops/v1/saas/labs"
            const val PLANS = "/ops/v1/saas/plans"
            const val PREFIX_LENGTH = 8
        }
    }
