package com.labos.test

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import org.awaitility.Awaitility.await
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.UUID

/** A lab whose blood count and blood group are priced, and a technologist of it. */
data class ResultsLab(
    val tenant: TestTenant,
    val cbc: UUID,
    val abo: UUID,
    val bench: RequestPostProcessor,
)

/** Results for tests (ADR-044): a lab to record them in, and its test results once results has made them. */
@Component
class TestResults(
    private val mvc: MockMvc,
    private val labs: TestLabs,
    private val json: JsonMapper,
) {
    /** A lab on an LIS plan with a blood count ([TestCatalog.BLOOD_COUNT]) and a blood group, priced. */
    fun lab(
        tenant: TestTenant = labs.tenants.create(),
        sensitiveCbc: Boolean = false,
    ): ResultsLab {
        val cbc = labs.pricedTest(tenant, "CBC", CBC_PAISE, parameters = TestCatalog.BLOOD_COUNT, sensitive = sensitiveCbc)
        val abo = labs.pricedTest(tenant, "ABO", ABO_PAISE, parameters = TestCatalog.BLOOD_GROUP)
        return ResultsLab(tenant, cbc, abo, labs.staff(tenant, StandardRole.TECHNOLOGIST))
    }

    /** The test results of [sampleId] by test code, once results has made all [count] of them from its acceptance. */
    fun await(
        bench: RequestPostProcessor,
        sampleId: String,
        count: Int,
    ): Map<String, UUID> {
        var found = emptyMap<String, UUID>()
        await().atMost(WAIT).until {
            val body = mvc.get(TEST_RESULTS) { with(bench) }.andReturn().response.contentAsString
            val codes = JsonPath.read<List<String>>(body, "$.items[?(@.sampleId == '$sampleId')].testCode")
            val ids = JsonPath.read<List<String>>(body, "$.items[?(@.sampleId == '$sampleId')].id")
            found = codes.zip(ids.map(UUID::fromString)).toMap()
            found.size == count
        }
        return found
    }

    /** Waits until [check] holds of the body of test result [id]. */
    fun awaitDetails(
        bench: RequestPostProcessor,
        id: UUID,
        check: (String) -> Boolean,
    ): String {
        val read = { mvc.get("$TEST_RESULTS/$id") { with(bench) }.andReturn().response.contentAsString }
        await().atMost(WAIT).until { check(read()) }
        // The read that first passed may straddle the change it waited for, and name the version before it.
        return read()
    }

    /**
     * [staff] enters [value] for [parameter] of test result [id], at [version], with [reason]: as a
     * rerun or a dilution when [repeat] says so, with the dilution's [dilutionFactor] (ADR-069).
     */
    fun enter(
        staff: RequestPostProcessor,
        id: UUID,
        parameter: String,
        version: Int,
        value: String,
        reason: String? = null,
        repeat: String? = null,
        dilutionFactor: Int? = null,
    ): ResultActionsDsl =
        mvc.put("$TEST_RESULTS/$id/parameters/$parameter") {
            with(staff)
            with(csrfToken())
            header("If-Match", "\"$version\"")
            contentType = MediaType.APPLICATION_JSON
            content =
                json.writeValueAsString(
                    buildMap<String, Any> {
                        put("value", value)
                        reason?.let { put("reason", it) }
                        repeat?.let { put("repeat", it) }
                        dilutionFactor?.let { put("dilutionFactor", it) }
                    },
                )
        }

    /** [staff] says [parameter] of test result [id] can't be measured, for [why], at [version] (ADR-144). */
    fun notMeasurable(
        staff: RequestPostProcessor,
        id: UUID,
        parameter: String,
        version: Int,
        why: String,
        more: Map<String, Any> = emptyMap(),
    ): ResultActionsDsl =
        mvc.put("$TEST_RESULTS/$id/parameters/$parameter") {
            with(staff)
            with(csrfToken())
            header("If-Match", "\"$version\"")
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("notMeasurable" to why) + more)
        }

    /** [staff] withdraws the values of test result [id], at [version], for [reason] (ADR-144). */
    fun withdraw(
        staff: RequestPostProcessor,
        id: UUID,
        version: Int,
        reason: String,
    ): ResultActionsDsl =
        mvc.put("$TEST_RESULTS/$id/withdrawal") {
            with(staff)
            with(csrfToken())
            header("If-Match", "\"$version\"")
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("reason" to reason))
        }

    /** What [staff] is shown of the results of [test] its active version's ranges change (ADR-145). */
    fun affected(
        staff: RequestPostProcessor,
        test: UUID,
    ): ResultActionsDsl = mvc.get("$RANGE_CORRECTIONS?testId=$test") { with(staff) }

    /** [staff] has the results [ids] of [test] read against the ranges of its version [version], for [reason]. */
    fun correctRanges(
        staff: RequestPostProcessor,
        test: UUID,
        version: UUID,
        ids: List<UUID>,
        reason: String,
    ): ResultActionsDsl =
        mvc.post(RANGE_CORRECTIONS) {
            with(staff)
            with(csrfToken())
            header("Idempotency-Key", UUID.randomUUID())
            contentType = MediaType.APPLICATION_JSON
            content =
                json.writeValueAsString(mapOf("testId" to test, "versionId" to version, "testResultIds" to ids, "reason" to reason))
        }

    /** [staff] validates test result [id], at [version]. */
    fun validate(
        staff: RequestPostProcessor,
        id: UUID,
        version: Int,
    ): ResultActionsDsl =
        mvc.put("$TEST_RESULTS/$id/validation") {
            with(staff)
            with(csrfToken())
            header("If-Match", "\"$version\"")
        }

    companion object {
        const val TEST_RESULTS = "/api/v1/results/test-results"
        const val RANGE_CORRECTIONS = "/api/v1/results/range-corrections"
        private const val CBC_PAISE = 45_000L
        private const val ABO_PAISE = 15_050L
        private val WAIT: Duration = Duration.ofSeconds(10)
    }
}
