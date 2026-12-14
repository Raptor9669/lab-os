package com.labos.platform.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.InMemoryStaffDirectory
import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.util.UUID

/** The lab admin sees the lab's staff and adds to them (guide §8.1, §22.3). */
@IntegrationTest
@Verifies("REQ-PLAT-017")
internal class StaffApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val signIn: TestSignIn,
        private val tenants: TestTenants,
        private val directory: InMemoryStaffDirectory,
    ) {
        @Test
        fun `the lab admin adds a staff member, who is invited and signs in holding their roles`() {
            val lab = tenants.create()
            val email = newEmail()

            add(lab, email, roles = """[{"role": "front-desk"}, {"role": "quality-manager", "siteId": "${lab.siteId}"}]""")
                .andExpect {
                    status { isCreated() }
                    header { string("Location", startsWith("$STAFF/")) }
                    header { string("ETag", "\"1\"") }
                    jsonPath("$.displayName") { value("Meera Menon") }
                    jsonPath("$.email") { value(email) }
                    jsonPath("$.status") { value("active") }
                    jsonPath("$.roles[0].role") { value("front-desk") }
                    jsonPath("$.roles[0].siteId") { doesNotExist() }
                    jsonPath("$.roles[1].role") { value("quality-manager") }
                    jsonPath("$.roles[1].siteId") { value(lab.siteId.toString()) }
                }

            val subject = directory.subjectOf(email).shouldNotBeNull()
            directory.isMember(lab.slug, subject) shouldBe true
            mvc
                .get(SESSION) { with(signIn.signedIn(signIn.identity(subject, lab.slug))) }
                .andExpect {
                    status { isOk() }
                    jsonPath("$.permissions") { value(org.hamcrest.Matchers.hasItem("consent.record.capture")) }
                }
        }

        @Test
        fun `the same request sent again adds the staff member once`() {
            val lab = tenants.create()
            val email = newEmail()
            val key = UUID.randomUUID()

            val first = idOf(add(lab, email, key = key).andExpect { status { isCreated() } })
            val again =
                idOf(
                    add(lab, email, key = key).andExpect {
                        status { isCreated() }
                        header { string("Idempotent-Replayed", "true") }
                    },
                )

            again shouldBe first
            emailsOn(lab).filter { it == email } shouldHaveSize 1
        }

        @Test
        fun `someone already on the lab's staff is refused, whatever the case of their email`() {
            val lab = tenants.create()
            val email = newEmail()
            add(lab, email).andExpect { status { isCreated() } }

            add(lab, email.uppercase()).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_STAFF_MEMBER_EXISTS") }
            }
        }

        @Test
        fun `someone who works for another lab keeps the account they have`() {
            val first = tenants.create()
            val second = tenants.create()
            val email = newEmail()
            add(first, email).andExpect { status { isCreated() } }

            add(second, email).andExpect { status { isCreated() } }

            val subject = directory.subjectOf(email).shouldNotBeNull()
            signIn.identity(subject, first.slug, second.slug).memberships.map { it.tenantId }.toSet() shouldBe
                setOf(first.tenantId, second.tenantId)
        }

        @Test
        fun `an active account counts towards the plan's limit on users, and nobody is invited past it`() {
            // This plan allows three users: the lab admin and two more.
            val lab = tenants.create(plan = "solo")
            tenants.addStaff(lab, StandardRole.FRONT_DESK)
            tenants.addStaff(lab, StandardRole.TECHNOLOGIST)
            val email = newEmail()

            add(lab, email).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_PLAN_LIMIT_REACHED") }
            }
            directory.subjectOf(email).shouldBeNull()
        }

        @Test
        fun `roles that can't be held together, or at a site the lab doesn't have, are refused`() {
            val lab = tenants.create()
            val refusals =
                mapOf(
                    """[{"role": "lab-admin", "siteId": "${lab.siteId}"}]""" to "PLATFORM_LAB_ADMIN_FOR_ONE_SITE",
                    """[{"role": "front-desk"}, {"role": "front-desk", "siteId": "${lab.siteId}"}]""" to "PLATFORM_ROLE_GRANTS_OVERLAP",
                    """[{"role": "front-desk", "siteId": "${UUID.randomUUID()}"}]""" to "PLATFORM_SITE_UNKNOWN",
                )

            refusals.forEach { (roles, code) ->
                val email = newEmail()
                add(lab, email, roles = roles).andExpect {
                    status { isUnprocessableContent() }
                    jsonPath("$.code") { value(code) }
                }
                directory.subjectOf(email).shouldBeNull()
            }
            add(lab, newEmail(), roles = "[]").andExpect { status { isBadRequest() } }
            add(lab, newEmail(), name = "   ").andExpect { status { isBadRequest() } }
        }

        @Test
        fun `the list shows every staff member in name order, a page at a time`() {
            val lab = tenants.create()
            listOf("Zoya Zaidi", "Arjun Rao", "meera menon").forEach {
                add(lab, newEmail(), name = it).andExpect { status { isCreated() } }
            }

            val names = mutableListOf<String>()
            var cursor: String? = null
            do {
                val page = list(lab, limit = 2, cursor = cursor).andExpect { status { isOk() } }.andReturn().response.contentAsString
                names += JsonPath.read<List<String>>(page, "$.items[*].displayName")
                cursor = runCatching { JsonPath.read<String>(page, "$.nextCursor") }.getOrNull()
            } while (cursor != null)

            names shouldHaveSize 4
            names.filterNot { it.startsWith("Admin ") } shouldContainExactly listOf("Arjun Rao", "meera menon", "Zoya Zaidi")
            names shouldBe names.sortedBy { it.lowercase() }
        }

        @Test
        fun `a cursor that no page gave is refused`() {
            val lab = tenants.create()

            list(lab, cursor = "not-a-cursor").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PLATFORM_STAFF_CURSOR_INVALID") }
            }
        }

        @Test
        fun `only the lab admin sees and adds staff, while anyone on staff lists the sites`() {
            val lab = tenants.create()
            val desk = signIn.asStaff(lab, tenants.addStaff(lab, StandardRole.FRONT_DESK))

            mvc.get(STAFF) { with(desk) }.andExpect { status { isForbidden() } }
            add(lab, newEmail(), actor = desk).andExpect { status { isForbidden() } }
            mvc.get(SITES) { with(desk) }.andExpect {
                status { isOk() }
                jsonPath("$.items[0].id") { value(lab.siteId.toString()) }
                jsonPath("$.items[0].code") { value("MAIN") }
                jsonPath("$.items[0].status") { value("active") }
            }
        }

        private fun add(
            lab: TestTenant,
            email: String,
            name: String = "Meera Menon",
            roles: String = """[{"role": "front-desk"}]""",
            key: UUID = UUID.randomUUID(),
            actor: RequestPostProcessor = signIn.asAdmin(lab),
        ): ResultActionsDsl =
            mvc.post(STAFF) {
                with(actor)
                with(csrfToken())
                header("Idempotency-Key", key.toString())
                contentType = MediaType.APPLICATION_JSON
                content = """{"displayName": "$name", "email": "$email", "roles": $roles}"""
            }

        private fun list(
            lab: TestTenant,
            limit: Int = 50,
            cursor: String? = null,
        ): ResultActionsDsl =
            mvc.get(STAFF) {
                with(signIn.asAdmin(lab))
                param("limit", limit.toString())
                cursor?.let { param("cursor", it) }
            }

        private fun emailsOn(lab: TestTenant): List<String> =
            JsonPath.read(list(lab).andReturn().response.contentAsString, "$.items[*].email")

        private fun idOf(result: ResultActionsDsl): String = JsonPath.read(result.andReturn().response.contentAsString, "$.id")

        private fun newEmail(): String = "staff-${UUID.randomUUID().toString().take(EMAIL_SUFFIX)}@labs.example"

        private companion object {
            const val STAFF = "/api/v1/platform/staff"
            const val SITES = "/api/v1/platform/sites"
            const val SESSION = "/api/v1/platform/session"
            const val EMAIL_SUFFIX = 12
        }
    }
