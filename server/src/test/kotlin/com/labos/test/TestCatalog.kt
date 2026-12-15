package com.labos.test

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/**
 * The lab's tests, made through the catalogue's API as the lab's own staff make them (ADR-037), for
 * the modules that price and order them. Each has one parameter, haemoglobin, with a placeholder
 * range: test data, not clinical content.
 */
@Component
class TestCatalog(
    private val mvc: MockMvc,
    private val tenants: TestTenants,
    private val signIn: TestSignIn,
    private val json: JsonMapper,
) {
    /** A test with [code] that the lab can order, collected in [tube]: its first version, approved by the pathologist. */
    fun orderable(
        lab: TestTenant,
        code: String,
        name: String = "Test $code",
        tube: String = "edta",
    ): UUID {
        val test = draft(lab, code, name, tube)
        approve(lab, test, testVersion = 1)
        return test
    }

    /**
     * A new version of [test], renamed [name], approved: the test's version moves on twice, so
     * [testVersion] is what it was before.
     */
    fun approveNewVersion(
        lab: TestTenant,
        test: UUID,
        testVersion: Int,
        name: String,
    ) {
        mvc
            .put("$TESTS/$test/draft") {
                with(signIn.asStaff(lab, tenants.addStaff(lab, StandardRole.LAB_ADMIN)))
                with(csrfToken())
                header("If-Match", "\"$testVersion\"")
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(version(name))
            }.andExpect { status { isOk() } }
        approve(lab, test, testVersion + 1)
    }

    /** A test with [code] that the lab can't order yet: its first version is still a draft. */
    fun draft(
        lab: TestTenant,
        code: String,
        name: String = "Test $code",
        tube: String = "edta",
    ): UUID {
        val body =
            mvc
                .post(TESTS) {
                    with(signIn.asStaff(lab, tenants.addStaff(lab, StandardRole.LAB_ADMIN)))
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(mapOf("code" to code, "version" to version(name, tube)))
                }.andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read(body, "$.id"))
    }

    private fun approve(
        lab: TestTenant,
        test: UUID,
        testVersion: Int,
    ) {
        mvc
            .put("$TESTS/$test/draft/review") {
                with(signIn.asStaff(lab, tenants.addStaff(lab, StandardRole.SIGNATORY)))
                with(csrfToken())
                header("If-Match", "\"$testVersion\"")
                contentType = MediaType.APPLICATION_JSON
                content = """{"decision": "approve"}"""
            }.andExpect { status { isOk() } }
    }

    private fun version(
        name: String,
        tube: String = "edta",
    ): Map<String, Any> =
        mapOf(
            "name" to name,
            "tube" to tube,
            "turnaroundHours" to mapOf("routine" to 6),
            "parameters" to
                listOf(
                    mapOf(
                        "code" to "HB",
                        "name" to "Haemoglobin",
                        "baseTest" to "HB",
                        "decimals" to 1,
                        "ranges" to listOf(mapOf("sex" to "any", "ageFromDays" to 0, "low" to 12, "high" to 17, "source" to "Placeholder")),
                    ),
                ),
        )

    private companion object {
        const val TESTS = "/api/v1/catalog/tests"
    }
}
