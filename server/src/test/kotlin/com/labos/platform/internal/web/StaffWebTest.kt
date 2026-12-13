package com.labos.platform.internal.web

import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestTenants
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/** The server serves the staff web build in `src/test/resources/staff-web`. */
@IntegrationTest
@Verifies("REQ-PLAT-013")
class StaffWebTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
        @param:LocalServerPort private val port: Int,
    ) {
        @ParameterizedTest
        @ValueSource(strings = ["/patients", "/patients/new", "/patients/0b4f6c1e-3a52-4d8e-9a77-2f1d5c8e6b90"])
        fun `the app's screens open the app, which every load revalidates`(path: String) {
            mvc.get(path) { accept(MediaType.TEXT_HTML) }.andExpect {
                status { isOk() }
                content { contentTypeCompatibleWith(MediaType.TEXT_HTML) }
                content { string(containsString("<div id=\"root\"></div>")) }
                header { string("Cache-Control", "no-cache") }
                header { string("Content-Security-Policy", containsString("script-src 'self'")) }
            }
        }

        @Test
        fun `the root opens the app`() {
            // MockMvc records a forward without following it, so this goes through Tomcat.
            val response =
                HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://localhost:$port/")).header("Accept", "text/html").build(),
                    HttpResponse.BodyHandlers.ofString(),
                )

            response.statusCode() shouldBe 200
            response.body() shouldContain "<div id=\"root\"></div>"
            response.headers().firstValue("Cache-Control").orElseThrow() shouldBe "no-cache"
        }

        @Test
        fun `hashed assets are kept for a year`() {
            mvc.get("/assets/app-3f9a1c.js").andExpect {
                status { isOk() }
                content { contentTypeCompatibleWith("text/javascript") }
                header { string("Cache-Control", "max-age=31536000, public, immutable") }
            }
        }

        @ParameterizedTest
        @ValueSource(strings = ["/assets/app-000000.js", "/favicon.ico", "/patients/report.pdf", "/oauth2/other", "/login/other"])
        fun `missing files and server paths never fall back to the app`(path: String) {
            mvc.get(path) { accept(MediaType.TEXT_HTML, MediaType.ALL) }.andExpect {
                status { isNotFound() }
                content { string(not(containsString("<div id=\"root\"></div>"))) }
            }
        }

        @Test
        fun `an unknown API path stays a problem`() {
            mvc.get("/api/v1/platform/nothing-here") { with(signIn.asAdmin(tenants.create())) }.andExpect {
                status { isNotFound() }
                content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.code") { value("PLATFORM_NOT_FOUND") }
            }
        }
    }
