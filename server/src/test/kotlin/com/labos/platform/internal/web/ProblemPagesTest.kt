package com.labos.platform.internal.web

import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestTenants
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor

/** What a browser tab shows when the server can't give it the file it opened (ADR-161). */
@IntegrationTest
@Verifies("REQ-PLAT-035")
class ProblemPagesTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
    ) {
        private val admin by lazy { signIn.asAdmin(tenants.create()) }

        @Test
        fun `a tab gets a page that says what to do next, with the problem's own status and the request ID, never its code`() {
            open("/api/v1/probe/rule-violation", admin).andExpect {
                status { isUnprocessableContent() }
                content { contentTypeCompatibleWith(MediaType.TEXT_HTML) }
                content { string(containsString("Something went wrong")) }
                content { string(containsString("Reference tab-request-1")) }
                content { string(not(containsString("PROBE_RULE_BROKEN"))) }
            }
            open("/api/v1/probe/no-such-thing", admin).andExpect {
                status { isNotFound() }
                content { string(containsString("There's nothing here".replace("'", "&#39;"))) }
            }
            open("/api/v1/probe/failure", admin).andExpect {
                status { isInternalServerError() }
                content { string(not(containsString("Internal detail"))) }
            }
        }

        @Test
        fun `a tab that isn't signed in is told to sign in, in the browser's language`() {
            open("/api/v1/probe/rule-violation").andExpect {
                status { isUnauthorized() }
                content { contentTypeCompatibleWith(MediaType.TEXT_HTML) }
                content { string(containsString("sign in to Lab OS again")) }
            }
            open("/api/v1/probe/rule-violation", language = "hi-IN,hi;q=0.9,en;q=0.8").andExpect {
                status { isUnauthorized() }
                content { string(containsString("आप साइन आउट हैं")) }
                content { string(containsString("lang=\"hi\"")) }
            }
            open("/api/v1/probe/rule-violation", language = "fr").andExpect { content { string(containsString("lang=\"en\"")) } }
        }

        @Test
        fun `the apps and other clients still get problem details`() {
            listOf("application/json, application/problem+json", "*/*", "not a type").forEach { accept ->
                open("/api/v1/probe/rule-violation", accept = accept).andExpect {
                    status { isUnauthorized() }
                    content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                }
            }
            open("/api/v1/probe/rule-violation", admin, accept = "*/*").andExpect {
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
            }
            mvc
                .post("/api/v1/probe/inputs") {
                    with(admin)
                    with(csrfToken())
                    header(HttpHeaders.ACCEPT, BROWSER)
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"code": "A1"}"""
                }.andExpect {
                    status { isBadRequest() }
                    content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                }
        }

        private fun open(
            path: String,
            staff: RequestPostProcessor? = null,
            accept: String = BROWSER,
            language: String = "en-IN",
        ): ResultActionsDsl =
            mvc.get(path) {
                staff?.let { with(it) }
                header(HttpHeaders.ACCEPT, accept)
                header(HttpHeaders.ACCEPT_LANGUAGE, language)
                header("X-Request-Id", "tab-request-1")
            }

        private companion object {
            /** What Chrome sends when it opens a link in a tab. */
            const val BROWSER = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8"
        }
    }
