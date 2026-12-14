package com.labos.platform.internal.security

import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestTenants
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** The ops console's host meets only the ops console's security, and no other host does (ADR-035). */
@IntegrationTest
@Verifies("REQ-PLAT-015")
class OpsConsoleSecurityTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
    ) {
        @Test
        fun `the ops API needs an operator's session and says so with a problem`() {
            mvc.get(OPERATOR_SESSION) { with(signIn.onOpsHost()) }.andExpect {
                status { isUnauthorized() }
                content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.code") { value("PLATFORM_NOT_SIGNED_IN") }
            }
        }

        @Test
        fun `an operator sees who they are and the operator permissions they hold`() {
            val response =
                mvc
                    .get(OPERATOR_SESSION) { with(signIn.asOperator()) }
                    .andExpect {
                        status { isOk() }
                        jsonPath("$.displayName") { value("Omkar Operator") }
                    }.andReturn()
                    .response.contentAsString

            response shouldContain "saas.lab.set-up"
            response shouldNotContain "identity."
            response shouldNotContain "consent."
        }

        @Test
        fun `the ops host refuses the staff API, even to a staff member's session`() {
            val admin = signIn.asAdmin(tenants.create())

            mvc.get(STAFF_SESSION) { with(signIn.onOpsHost()) }.andExpect {
                status { isUnauthorized() }
                jsonPath("$.code") { value("PLATFORM_NOT_SIGNED_IN") }
            }
            mvc
                .get(STAFF_SESSION) {
                    with(admin)
                    with(signIn.onOpsHost())
                }.andExpect {
                    status { isForbidden() }
                    jsonPath("$.code") { value("PLATFORM_PERMISSION_DENIED") }
                }
            mvc.get(STAFF_SESSION) { with(signIn.asOperator()) }.andExpect { status { isForbidden() } }
        }

        @Test
        fun `the staff host refuses the ops API, even to an operator's session`() {
            val operator = signIn.asOperator()

            mvc.get(OPERATOR_SESSION).andExpect {
                status { isUnauthorized() }
                jsonPath("$.code") { value("PLATFORM_NOT_SIGNED_IN") }
            }
            mvc.get(OPERATOR_SESSION) { with(signIn.asAdmin(tenants.create())) }.andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_PERMISSION_DENIED") }
            }
            mvc
                .get(OPERATOR_SESSION) {
                    with(operator)
                    with(onStaffHost())
                }.andExpect { status { isForbidden() } }
            mvc
                .get(STAFF_SESSION) {
                    with(operator)
                    with(onStaffHost())
                }.andExpect {
                    status { isForbidden() }
                    jsonPath("$.code") { value("PLATFORM_PERMISSION_DENIED") }
                }
        }

        @Test
        fun `signing in on the ops host starts at the ops realm with PKCE, and never at the staff realm`() {
            val location =
                checkNotNull(
                    mvc
                        .get("/oauth2/authorization/ops") { with(signIn.onOpsHost()) }
                        .andExpect { status { is3xxRedirection() } }
                        .andReturn()
                        .response.redirectedUrl,
                )

            location shouldContain "http://keycloak.invalid/realms/ops/protocol/openid-connect/auth"
            location shouldContain "code_challenge_method=S256"
            location shouldContain "redirect_uri=http://ops.labos.test/login/oauth2/code/ops"
            mvc.get("/oauth2/authorization/staff") { with(signIn.onOpsHost()) }.andExpect { status { isNotFound() } }
            mvc.get("/oauth2/authorization/ops").andExpect { status { isNotFound() } }
        }

        @Test
        fun `the ops host never serves the patient pages or the actuator`() {
            mvc.get("/c/an-invitation-token") { with(signIn.asOperator()) }.andExpect { status { isForbidden() } }
            mvc.get("/actuator/health") { with(signIn.asOperator()) }.andExpect { status { isForbidden() } }
        }

        @Test
        fun `an operator's session ends after its maximum lifetime, however active`() {
            val nineHoursAgo = Instant.now().minus(Duration.ofHours(9))

            mvc.get(OPERATOR_SESSION) {
                with(signIn.signedIn(OperatorIdentity(UUID.randomUUID(), "Omkar Operator", nineHoursAgo)))
            }.andExpect {
                status { isUnauthorized() }
                jsonPath("$.code") { value("PLATFORM_SESSION_EXPIRED") }
            }
        }

        @Test
        fun `the ops host's responses carry the security headers, with the ops realm the only other place forms go`() {
            val response = mvc.get(OPERATOR_SESSION) { with(signIn.asOperator()) }.andReturn().response

            val policy = checkNotNull(response.getHeader("Content-Security-Policy"))
            policy shouldContain "script-src 'self'"
            policy shouldContain "form-action 'self' http://keycloak.invalid"
            response.getHeader("X-Frame-Options") shouldBe "DENY"
            response.getHeader("Referrer-Policy") shouldBe "same-origin"
        }

        /** Moves a request signed in on the ops host to the staff web's host, as a stolen cookie would be. */
        private fun onStaffHost() =
            RequestPostProcessor { request ->
                request.serverName = "localhost"
                request
            }

        private companion object {
            const val OPERATOR_SESSION = "/ops/v1/platform/session"
            const val STAFF_SESSION = "/api/v1/platform/session"
        }
    }
