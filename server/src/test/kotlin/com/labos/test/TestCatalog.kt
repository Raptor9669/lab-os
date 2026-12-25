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
    /**
     * A test with [code] that the lab can order, collected in [tube] and measuring [parameters]: its
     * first version, approved by the pathologist.
     */
    fun orderable(
        lab: TestTenant,
        code: String,
        name: String = "Test $code",
        tube: String = "edta",
        parameters: List<Map<String, Any>> = listOf(HAEMOGLOBIN),
        sensitive: Boolean = false,
        urgentHours: Int? = null,
        department: String = HAEMATOLOGY,
        stability: Map<String, Any>? = null,
        timing: Map<String, Any>? = null,
        reportComment: Map<String, Any>? = null,
    ): UUID {
        val test = draft(lab, code, name, tube, parameters, sensitive, urgentHours, department, stability, timing, reportComment)
        approve(lab, test, testVersion = 1)
        return test
    }

    /**
     * A new version of [test], renamed [name] and measuring [parameters], approved: the test's version moves on twice, so
     * [testVersion] is what it was before.
     */
    fun approveNewVersion(
        lab: TestTenant,
        test: UUID,
        testVersion: Int,
        name: String,
        parameters: List<Map<String, Any>> = listOf(HAEMOGLOBIN),
    ) {
        mvc
            .put("$TESTS/$test/draft") {
                with(signIn.asStaff(lab, tenants.addStaff(lab, StandardRole.LAB_ADMIN)))
                with(csrfToken())
                header("If-Match", "\"$testVersion\"")
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(version(name, parameters = parameters))
            }.andExpect { status { isOk() } }
        approve(lab, test, testVersion + 1)
    }

    /** A test with [code] that the lab can't order yet: its first version is still a draft. */
    fun draft(
        lab: TestTenant,
        code: String,
        name: String = "Test $code",
        tube: String = "edta",
        parameters: List<Map<String, Any>> = listOf(HAEMOGLOBIN),
        sensitive: Boolean = false,
        urgentHours: Int? = null,
        department: String = HAEMATOLOGY,
        stability: Map<String, Any>? = null,
        timing: Map<String, Any>? = null,
        reportComment: Map<String, Any>? = null,
    ): UUID {
        val body =
            mvc
                .post(TESTS) {
                    with(signIn.asStaff(lab, tenants.addStaff(lab, StandardRole.LAB_ADMIN)))
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        json.writeValueAsString(
                            mapOf(
                                "code" to code,
                                "version" to
                                    version(name, tube, parameters, sensitive, urgentHours, department, stability, timing, reportComment),
                            ),
                        )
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
                content = """{"decision": "approve", "rangeGapsReason": "Placeholder ranges"}"""
            }.andExpect { status { isOk() } }
    }

    private fun version(
        name: String,
        tube: String = "edta",
        parameters: List<Map<String, Any>> = listOf(HAEMOGLOBIN),
        sensitive: Boolean = false,
        urgentHours: Int? = null,
        department: String = HAEMATOLOGY,
        stability: Map<String, Any>? = null,
        timing: Map<String, Any>? = null,
        reportComment: Map<String, Any>? = null,
    ): Map<String, Any> =
        mapOf(
            "name" to name,
            "department" to department,
            "tube" to tube,
            "turnaroundHours" to listOfNotNull("routine" to ROUTINE_HOURS, urgentHours?.let { "urgent" to it }).toMap(),
            "parameters" to parameters,
            "sensitive" to sensitive,
        ) +
            listOfNotNull(
                stability?.let { "stability" to it },
                timing?.let { "timing" to it },
                reportComment?.let { "reportComment" to it },
            )

    companion object {
        const val HAEMATOLOGY = "haematology"

        private const val TESTS = "/api/v1/catalog/tests"

        /** The routine turnaround target, in hours, of every test made here. */
        const val ROUTINE_HOURS = 6

        /** Haemoglobin, in g/dL to one decimal, with one placeholder range for anyone. */
        val HAEMOGLOBIN: Map<String, Any> =
            mapOf(
                "code" to "HB",
                "name" to "Haemoglobin",
                "baseTest" to "HB",
                "decimals" to 1,
                "ranges" to listOf(mapOf("sex" to "any", "ageFromDays" to 0, "low" to 12, "high" to 17, "source" to "Placeholder")),
            )

        /**
         * A blood count's parameters, as results are tested with them: haemoglobin with ranges for
         * women and men, and the leucocyte count to two decimals. Placeholder ranges.
         */
        val BLOOD_COUNT: List<Map<String, Any>> =
            listOf(
                parameter("HB", "HB", 1, range("female", 12, 15.5), range("male", 13, 17)),
                parameter("TLC", "TLC", 2, range("any", 4, 11)),
            )

        /** Haemoglobin with placeholder critical limits below 7 and above 20 (ADR-068): test data, not clinical content. */
        val CRITICAL_HAEMOGLOBIN: List<Map<String, Any>> =
            listOf(parameter("HB", "HB", 1, range("any", 12, 15.5, criticalLow = 7, criticalHigh = 20)))

        /** The same, with placeholder values no one can have, below 1 and above 30 (ADR-160): test data, not clinical content. */
        val BOUNDED_HAEMOGLOBIN: List<Map<String, Any>> =
            CRITICAL_HAEMOGLOBIN.map { it + mapOf("possible" to mapOf("low" to 1, "high" to 30, "source" to "Placeholder")) }

        /**
         * Haemoglobin with a placeholder range for anyone, and others for women in their first and
         * second trimesters (ADR-110). Test data, not clinical content.
         */
        val HAEMOGLOBIN_BY_TRIMESTER: List<Map<String, Any>> =
            listOf(
                parameter(
                    "HB",
                    "HB",
                    1,
                    range("any", 12, 15.5, criticalLow = 7),
                    range("female", 11, 14, criticalLow = 8, trimester = "first"),
                    range("female", 10, 13, criticalLow = 8, trimester = "second"),
                ),
            )

        /**
         * Haemoglobin with a placeholder delta rule (ADR-070): at most 2.0 g/dL or 20% from the
         * patient's last value within 30 days. Test data, not clinical content.
         */
        val DELTA_HAEMOGLOBIN: List<Map<String, Any>> =
            listOf(
                parameter("HB", "HB", 1, range("any", 12, 15.5)) +
                    mapOf("delta" to mapOf("maxChange" to 2, "maxPercent" to 20, "withinDays" to 30, "source" to "Placeholder")),
            )

        /**
         * Two measured parameters and a third worked out from them (ADR-071): `{A} / {B} * 10`. An
         * invented formula on placeholder ranges: test data, not clinical content.
         */
        val CALCULATED_RATIO: List<Map<String, Any>> =
            listOf(
                parameter("A", "HB", 1, range("any", 12, 15.5)),
                parameter("B", "TLC", 2, range("any", 4, 11)),
                parameter("R", "HB", 1, range("any", 20, 40)) +
                    mapOf("calculation" to mapOf("formula" to "{A} / {B} * 10", "source" to "Placeholder")),
            )

        /** An invented value worked out from another by the patient's sex, for anyone from 1 year (ADR-149). */
        val CALCULATED_BY_SEX: List<Map<String, Any>> =
            listOf(
                parameter("A", "HB", 1, range("any", 12, 15.5)),
                parameter("R", "HB", 1, range("any", 20, 40)) +
                    mapOf("calculation" to mapOf("formula" to "agefrom(1, {A} * sex(2, 3))", "source" to "Placeholder")),
            )

        /** Haemoglobin whose placeholder low limit was typed as 11, and as it should have been, 12 (ADR-145). */
        val WRONG_RANGE: List<Map<String, Any>> = listOf(parameter("HB", "HB", 1, range("any", 11, 17)))
        val CORRECTED_RANGE: List<Map<String, Any>> = listOf(parameter("HB", "HB", 1, range("any", 12, 17)))

        /** A blood group, reported as text. */
        val BLOOD_GROUP: List<Map<String, Any>> = listOf(parameter("ABO", "ABO", null))

        /**
         * A rapid card read from an answer list, its first answer marked abnormal, and the reader's
         * notes as a narrative (ADR-067). Invented answers: test data, not clinical content.
         */
        val RAPID_CARD: List<Map<String, Any>> =
            listOf(
                parameter("CARD", "ABO", null) +
                    mapOf(
                        "answers" to
                            listOf(mapOf("label" to "Positive", "abnormal" to true), mapOf("label" to "Negative", "abnormal" to false)),
                    ),
                parameter("NOTES", "ABO", null) + mapOf("narrative" to true),
            )

        /** A parameter of [baseTest] with [ranges], each a map as the catalogue's API takes it. */
        fun parameter(
            code: String,
            baseTest: String,
            decimals: Int?,
            vararg ranges: Map<String, Any>,
        ): Map<String, Any> =
            buildMap {
                put("code", code)
                put("name", "Parameter $code")
                put("baseTest", baseTest)
                decimals?.let { put("decimals", it) }
                put("ranges", ranges.toList())
            }

        /** A placeholder range: test data, not clinical content. */
        fun range(
            sex: String,
            low: Number?,
            high: Number?,
            ageFromDays: Int = 0,
            ageToDays: Int? = null,
            criticalLow: Number? = null,
            criticalHigh: Number? = null,
            trimester: String? = null,
        ): Map<String, Any> =
            buildMap {
                put("sex", sex)
                put("ageFromDays", ageFromDays)
                ageToDays?.let { put("ageToDays", it) }
                low?.let { put("low", it) }
                high?.let { put("high", it) }
                criticalLow?.let { put("criticalLow", it) }
                criticalHigh?.let { put("criticalHigh", it) }
                trimester?.let { put("trimester", it) }
                put("source", "Placeholder")
            }
    }
}
