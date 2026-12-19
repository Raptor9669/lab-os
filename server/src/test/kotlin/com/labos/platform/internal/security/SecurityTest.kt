package com.labos.platform.internal.security

import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestTenants
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import jakarta.servlet.http.Cookie
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant

@IntegrationTest
@Verifies("REQ-SEC-003")
class SecurityTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
        @param:LocalServerPort private val port: Int,
    ) {
        @Test
        fun `the API needs a session and says so with a problem`() {
            mvc.get("/api/v1/platform/session").andExpect {
                status { isUnauthorized() }
                content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.code") { value("PLATFORM_NOT_SIGNED_IN") }
                header { exists("X-Request-Id") }
            }
        }

        @Test
        fun `changing data needs the CSRF cookie echoed in the header`() {
            val admin = signIn.asAdmin(tenants.create())
            val sentCookie = Cookie("XSRF-TOKEN", "first-token")
            val invalid: List<Pair<Cookie?, String?>> = listOf(null to null, sentCookie to null, sentCookie to "other-token")

            invalid.forEach { (cookie, header) ->
                mvc
                    .post("/api/v1/probe/inputs") {
                        with(admin)
                        cookie?.let { cookie(it) }
                        header?.let { header("X-XSRF-TOKEN", it) }
                        contentType = MediaType.APPLICATION_JSON
                        content = """{"name": "Sample"}"""
                    }.andExpect {
                        status { isForbidden() }
                        jsonPath("$.code") { value("PLATFORM_CSRF_TOKEN_INVALID") }
                    }
            }
            mvc
                .post("/api/v1/probe/inputs") {
                    with(admin)
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"name": "Sample"}"""
                }.andExpect { status { isOk() } }
        }

        @Test
        fun `a browser gets a session cookie only scripts cannot read and a CSRF cookie the staff web can`() {
            // Starting sign-in opens a session and passes the CSRF filter. Tomcat, not MockMvc, writes the
            // cookies here, so the attributes are the ones a browser receives.
            val response =
                HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://localhost:$port/oauth2/authorization/staff")).build(),
                    HttpResponse.BodyHandlers.discarding(),
                )
            val cookies = response.headers().allValues("Set-Cookie").associateBy { it.substringBefore('=') }

            cookies.keys shouldBe setOf("LABOS_SESSION", "XSRF-TOKEN")
            attributesOf(cookies.getValue("LABOS_SESSION")) shouldContainExactlyInAnyOrder
                listOf("Path=/", "Secure", "HttpOnly", "SameSite=Strict")
            attributesOf(cookies.getValue("XSRF-TOKEN")) shouldContainExactlyInAnyOrder listOf("Path=/", "Secure", "SameSite=Strict")
        }

        @Test
        fun `a session ends after its maximum lifetime, however active`() {
            val tenant = tenants.create()
            val identity = signIn.identity(tenant.adminSubject, tenant.slug)
            val thirteenHoursAgo = identity.copy(signedInAt = Instant.now().minus(Duration.ofHours(13)))

            mvc.get("/api/v1/platform/session") { with(signIn.signedIn(thirteenHoursAgo)) }.andExpect {
                status { isUnauthorized() }
                jsonPath("$.code") { value("PLATFORM_SESSION_EXPIRED") }
            }
            // Loading the app itself goes on signed out, so the app can say what happened.
            mvc.get("/patients") { with(signIn.signedIn(thirteenHoursAgo)) }.andExpect { status { isOk() } }
        }

        @Test
        @Verifies("REQ-SEC-004")
        fun `responses carry the security headers`() {
            val response = mvc.get("/api/v1/platform/session") { with(signIn.asAdmin(tenants.create())) }.andReturn().response

            val policy = checkNotNull(response.getHeader("Content-Security-Policy"))
            policy shouldContain "default-src 'self'"
            policy shouldContain "script-src 'self'"
            policy shouldContain "frame-ancestors 'none'"
            policy shouldContain "form-action 'self' http://keycloak.invalid"
            response.getHeader("X-Frame-Options") shouldBe "DENY"
            response.getHeader("X-Content-Type-Options") shouldBe "nosniff"
            response.getHeader("Referrer-Policy") shouldBe "same-origin"
        }

        @Test
        fun `health is public but other actuator endpoints are not`() {
            mvc.get("/actuator/health/liveness").andExpect { status { isOk() } }
            mvc.get("/actuator/env").andExpect { status { is3xxRedirection() } }
        }

        @Test
        fun `signing in starts at Keycloak with PKCE`() {
            val location =
                checkNotNull(
                    mvc
                        .get("/oauth2/authorization/staff")
                        .andExpect { status { is3xxRedirection() } }
                        .andReturn()
                        .response.redirectedUrl,
                )

            location shouldContain "http://keycloak.invalid/realms/staff/protocol/openid-connect/auth"
            location shouldContain "code_challenge_method=S256"
            location shouldContain "scope=openid%20organization"
            location shouldNotContain "prompt="
        }

        @Test
        @Verifies("REQ-SEC-007")
        fun `signing in again asks Keycloak for every factor afresh, and no other prompt passes through`() {
            fun signInFrom(path: String): String =
                checkNotNull(mvc.get(path).andExpect { status { is3xxRedirection() } }.andReturn().response.redirectedUrl)

            val afresh = signInFrom("/oauth2/authorization/staff?prompt=login")
            afresh shouldContain "prompt=login"
            afresh shouldContain "code_challenge_method=S256"
            afresh shouldContain "nonce="
            signInFrom("/oauth2/authorization/staff?prompt=none") shouldNotContain "prompt="
        }

        @Test
        @Verifies("REQ-SEC-006")
        fun `signing out ends the Keycloak session too, and tells a script where to go`() {
            val admin = signIn.asAdmin(tenants.create())
            val keycloakSignOut =
                "http://keycloak.invalid/realms/staff/protocol/openid-connect/logout" +
                    "?id_token_hint=test-token&post_logout_redirect_uri=http://localhost/"

            mvc
                .post("/logout") {
                    with(admin)
                    with(csrfToken())
                    accept = MediaType.APPLICATION_JSON
                }.andExpect {
                    status { isOk() }
                    header { string("Cache-Control", "no-store") }
                    jsonPath("$.redirectUrl") { value(keycloakSignOut) }
                    cookie { maxAge("XSRF-TOKEN", 0) }
                }
            mvc
                .post("/logout") {
                    with(admin)
                    with(csrfToken())
                }.andExpect {
                    status { is3xxRedirection() }
                    redirectedUrl(keycloakSignOut)
                }
        }

        @Test
        @Verifies("REQ-SEC-006")
        fun `another site cannot sign a user out`() {
            mvc.post("/logout") { with(signIn.asAdmin(tenants.create())) }.andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_CSRF_TOKEN_INVALID") }
            }
        }

        private fun attributesOf(setCookie: String): List<String> = setCookie.split(';').drop(1).map { it.trim() }
    }
