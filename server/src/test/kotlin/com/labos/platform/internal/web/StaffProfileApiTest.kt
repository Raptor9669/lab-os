package com.labos.platform.internal.web

import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.util.UUID

/** The staff registry (guide §22.3, ADR-047): invented names, councils and registration numbers. */
@IntegrationTest
@Verifies("REQ-PLAT-023")
internal class StaffProfileApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
    ) {
        @Test
        fun `the lab admin records a signatory's qualifications and council registration, and the staff member shows them`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.tenants.addStaff(tenant, StandardRole.SIGNATORY).userId.value

            mvc.get("$STAFF/$signatory") { with(admin) }.andExpect { jsonPath("$.profile") { doesNotExist() } }
            change(admin, signatory, 1, PROFILE).andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.version") { value(2) }
                jsonPath("$.profile.registeredName") { value("Dr Fixture Signatory") }
                jsonPath("$.profile.qualifications[*].subject") { value(contains("pathology", "biochemistry")) }
                jsonPath("$.profile.qualifications[*].degree") { value(contains("md", "dnb")) }
                jsonPath("$.profile.councilRegistration.council") { value("Fixture Medical Council") }
                jsonPath("$.profile.councilRegistration.number") { value("FMC/2011/0451") }
                jsonPath("$.profile.councilRegistration.validUntil") { value("2030-03-31") }
            }
            mvc.get("$STAFF/$signatory") { with(admin) }.andExpect {
                jsonPath("$.profile.registeredName") { value("Dr Fixture Signatory") }
                jsonPath("$.version") { value(2) }
            }
            // The same profile again changes nothing; one made on an older version is refused.
            change(admin, signatory, 2, PROFILE).andExpect { header { string("ETag", "\"2\"") } }
            change(admin, signatory, 1, NO_RENEWAL).andExpect { status { isPreconditionFailed() } }
            change(admin, signatory, 2, NO_RENEWAL).andExpect {
                header { string("ETag", "\"3\"") }
                jsonPath("$.profile.councilRegistration.validUntil") { doesNotExist() }
            }

            labs.audited(tenant, "platform.user") shouldContainExactly
                listOf("platform.user.created", "platform.user.profile-changed", "platform.user.profile-changed")
        }

        @Test
        fun `a blank name, a qualification given twice or a malformed number is refused, field by field`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.tenants.addStaff(tenant, StandardRole.SIGNATORY).userId.value
            val invalid =
                """
                {"registeredName": "   ",
                 "qualifications": [{"degree": "md", "subject": "pathology"}, {"degree": "md", "subject": "pathology"}],
                 "councilRegistration": {"council": "F", "number": "FMC<0451>"}}
                """.trimIndent()

            change(admin, signatory, 1, invalid).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PLATFORM_STAFF_PROFILE_INVALID") }
                jsonPath("$.errors[*].field") {
                    value(contains("registeredName", "qualifications[1]", "councilRegistration.council", "councilRegistration.number"))
                }
            }
        }

        @Test
        fun `only the lab admin records a profile, and only for their own lab's staff`() {
            val tenant = labs.tenants.create()
            val signatory = labs.tenants.addStaff(tenant, StandardRole.SIGNATORY).userId.value
            val elsewhere = labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN)

            change(labs.staff(tenant, StandardRole.SIGNATORY), signatory, 1, PROFILE).andExpect { status { isForbidden() } }
            change(elsewhere, signatory, 1, PROFILE).andExpect { status { isNotFound() } }
            change(labs.staff(tenant, StandardRole.LAB_ADMIN), UUID.randomUUID(), 1, PROFILE).andExpect { status { isNotFound() } }
        }

        private fun change(
            staff: RequestPostProcessor,
            user: UUID,
            version: Int,
            profile: String,
        ): ResultActionsDsl =
            mvc.put("$STAFF/$user/profile") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = profile
            }

        private companion object {
            const val STAFF = "/api/v1/platform/staff"

            val PROFILE =
                """
                {"registeredName": " Dr  Fixture Signatory ",
                 "qualifications": [{"degree": "md", "subject": "pathology"}, {"degree": "dnb", "subject": "biochemistry"}],
                 "councilRegistration": {"council": " Fixture Medical Council ", "number": " FMC/2011/0451 ", "validUntil": "2030-03-31"}}
                """.trimIndent()

            val NO_RENEWAL =
                """
                {"registeredName": "Dr Fixture Signatory",
                 "qualifications": [{"degree": "md", "subject": "pathology"}, {"degree": "dnb", "subject": "biochemistry"}],
                 "councilRegistration": {"council": "Fixture Medical Council", "number": "FMC/2011/0451"}}
                """.trimIndent()
        }
    }
