package com.labos.platform.internal.web

import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestTenants
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.json.JsonMapper

@IntegrationTest
@Verifies("REQ-PLAT-010")
class ProblemDetailsTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
        private val mapper: JsonMapper,
    ) {
        private val admin by lazy { signIn.asAdmin(tenants.create()) }

        @Test
        fun `a broken business rule is a 422 problem with a stable code, a title and a translation key`() {
            val response =
                mvc
                    .get("/api/v1/probe/rule-violation") { with(admin) }
                    .andExpect {
                        status { isUnprocessableContent() }
                        content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
                        jsonPath("$.type") { value("urn:labos:problem:PROBE_RULE_BROKEN") }
                        jsonPath("$.title") { value("A probe rule was broken") }
                        jsonPath("$.status") { value(422) }
                        jsonPath("$.code") { value("PROBE_RULE_BROKEN") }
                        jsonPath("$.i18nKey") { value("errors.PROBE_RULE_BROKEN") }
                        jsonPath("$.properties") { doesNotExist() }
                        jsonPath("$.detail") { doesNotExist() }
                    }.andReturn()
                    .response

            mapper.readTree(response.contentAsString)["requestId"].asString() shouldBe response.getHeader("X-Request-Id")
        }

        @Test
        @Verifies("REQ-PLAT-011")
        fun `every response carries a request ID, the caller's when it is safe`() {
            val generated = mvc.get("/api/v1/probe/rule-violation") { with(admin) }.andReturn().response
            checkNotNull(generated.getHeader("X-Request-Id")) shouldMatch Regex("^[0-9a-f-]{36}$")

            mvc
                .get("/api/v1/probe/rule-violation") {
                    with(admin)
                    header("X-Request-Id", "spa-0f3c9a1b")
                }.andExpect {
                    header { string("X-Request-Id", "spa-0f3c9a1b") }
                    jsonPath("$.requestId") { value("spa-0f3c9a1b") }
                }

            val forged = mvc.get("/api/v1/probe/rule-violation") { header("X-Request-Id", "x\nforged log line") }.andReturn().response
            checkNotNull(forged.getHeader("X-Request-Id")) shouldMatch Regex("^[0-9a-f-]{36}$")
        }

        @Test
        fun `an unexpected failure is a bare 500 without internal detail`() {
            val body =
                mvc
                    .get("/api/v1/probe/failure") { with(admin) }
                    .andExpect {
                        status { isInternalServerError() }
                        jsonPath("$.code") { value("PLATFORM_INTERNAL_ERROR") }
                        jsonPath("$.title") { value("Something went wrong") }
                    }.andReturn()
                    .response.contentAsString

            body shouldNotContain "Internal detail"
            body shouldNotContain "IllegalStateException"
            body shouldNotContain "at com.labos"
        }

        @Test
        fun `invalid input names each field and constraint, never the value`() {
            val body =
                mvc
                    .post("/api/v1/probe/inputs") {
                        with(admin)
                        with(csrfToken())
                        contentType = MediaType.APPLICATION_JSON
                        content = """{"name": " ", "code": "WAY-TOO-LONG-CODE"}"""
                    }.andExpect {
                        status { isBadRequest() }
                        jsonPath("$.code") { value("PLATFORM_INVALID_REQUEST") }
                        jsonPath("$.errors[?(@.field == 'name')].code") { value("NotBlank") }
                        jsonPath("$.errors[?(@.field == 'code')].code") { value("Size") }
                    }.andReturn()
                    .response.contentAsString

            body shouldNotContain "WAY-TOO-LONG-CODE"
        }

        @Test
        fun `a missing required field is named, and malformed JSON is just invalid`() {
            mvc
                .post("/api/v1/probe/inputs") {
                    with(admin)
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"code": "A1"}"""
                }.andExpect {
                    status { isBadRequest() }
                    jsonPath("$.errors[0].field") { value("name") }
                }

            mvc
                .post("/api/v1/probe/inputs") {
                    with(admin)
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"name": """
                }.andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("PLATFORM_INVALID_REQUEST") }
                }
        }

        @Test
        fun `spring's own failures keep their status and get a platform code`() {
            mvc.get("/api/v1/probe/no-such-thing") { with(admin) }.andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("PLATFORM_NOT_FOUND") }
            }
            mvc
                .put("/api/v1/probe/rule-violation") {
                    with(admin)
                    with(csrfToken())
                }.andExpect {
                    status { isMethodNotAllowed() }
                    jsonPath("$.code") { value("PLATFORM_METHOD_NOT_ALLOWED") }
                }
            mvc
                .post("/api/v1/probe/inputs") {
                    with(admin)
                    with(csrfToken())
                    contentType = MediaType.TEXT_PLAIN
                    content = "name"
                }.andExpect {
                    status { isUnsupportedMediaType() }
                    jsonPath("$.code") { value("PLATFORM_UNSUPPORTED_MEDIA_TYPE") }
                }
        }
    }
