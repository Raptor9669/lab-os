package com.labos.test

import com.jayway.jsonpath.JsonPath
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A control material's reading in a QC run: its material, the parameter, and the value. */
data class QcReading(
    val material: UUID,
    val parameter: String,
    val value: String,
)

/** Internal QC for tests (ADR-083): materials, targets and runs, as staff record them. Invented lots and numbers. */
@Component
class TestQuality(
    private val mvc: MockMvc,
    private val json: JsonMapper,
) {
    /** A material at [level], expiring in a year, added by [signatory]. */
    fun material(
        signatory: RequestPostProcessor,
        level: Int,
        lot: String = "LOT-$level",
        name: String = "Haematology control",
    ): UUID =
        id(
            mvc
                .post(MATERIALS) {
                    sendJson(signatory, mapOf("name" to name, "lot" to lot, "level" to level, "expiresOn" to LocalDate.now().plusYears(1)))
                }.andExpect { status { isCreated() } },
        )

    /** [signatory]'s target for [parameter] of [test] on [analyzer] with [material]. */
    fun target(
        signatory: RequestPostProcessor,
        analyzer: UUID,
        test: UUID,
        material: UUID,
        mean: String,
        sd: String,
        parameter: String = "HB",
    ): ResultActionsDsl =
        mvc.post(TARGETS) {
            sendJson(
                signatory,
                mapOf(
                    "analyzerId" to analyzer,
                    "testId" to test,
                    "parameterCode" to parameter,
                    "materialId" to material,
                    "mean" to mean.toBigDecimal(),
                    "sd" to sd.toBigDecimal(),
                    "source" to "20 runs of the lot",
                ),
            )
        }

    /** [signatory] says [sampleId] on [analyzer] is [material], or none. */
    fun control(
        signatory: RequestPostProcessor,
        analyzer: UUID,
        sampleId: String,
        material: UUID?,
    ): ResultActionsDsl =
        mvc.put(CONTROL_IDS) {
            sendJson(
                signatory,
                buildMap {
                    put("analyzerId", analyzer)
                    put("sampleId", sampleId)
                    material?.let { put("materialId", it) }
                },
            )
        }

    /** [signatory] chooses what happens to results measured without a QC run that passed in [withinHours] (ADR-145). */
    fun require(
        signatory: RequestPostProcessor,
        whenMissing: String,
        withinHours: Int = 24,
    ): ResultActionsDsl = mvc.put(REQUIREMENT) { sendJson(signatory, mapOf("whenMissing" to whenMissing, "withinHours" to withinHours)) }

    /** [bench]'s QC run of [test] on [analyzer] at [runAt], with [readings]. */
    fun run(
        bench: RequestPostProcessor,
        analyzer: UUID,
        test: UUID,
        vararg readings: QcReading,
        runAt: Instant = Instant.now(),
    ): ResultActionsDsl =
        mvc.post(RUNS) {
            sendJson(
                bench,
                mapOf(
                    "analyzerId" to analyzer,
                    "testId" to test,
                    "runAt" to runAt.toString(),
                    "readings" to
                        readings.map {
                            mapOf(
                                "materialId" to it.material,
                                "parameterCode" to it.parameter,
                                "value" to it.value.toBigDecimal(),
                            )
                        },
                ),
            )
        }

    /** [staff]'s corrective action for [violation], seen at [version]. */
    fun resolve(
        staff: RequestPostProcessor,
        violation: UUID,
        version: Int = 1,
        correctiveAction: String? = CORRECTIVE_ACTION,
        resultsReview: String? = null,
    ): ResultActionsDsl =
        mvc.post("$VIOLATIONS/$violation/resolution") {
            with(staff)
            with(csrfToken())
            header("If-Match", "\"$version\"")
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("correctiveAction" to correctiveAction, "resultsReview" to resultsReview))
        }

    /** [staff] records what was done about [violation], and whether the rules start afresh from it (ADR-126). */
    fun recordAction(
        staff: RequestPostProcessor,
        violation: UUID,
        countsAfresh: Boolean,
        version: Int = 1,
    ): ResultActionsDsl =
        mvc.post("$VIOLATIONS/$violation/corrective-action") {
            with(staff)
            with(csrfToken())
            header("If-Match", "\"$version\"")
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("correctiveAction" to CORRECTIVE_ACTION, "countsAfresh" to countsAfresh))
        }

    private fun MockHttpServletRequestDsl.sendJson(
        staff: RequestPostProcessor,
        body: Map<String, Any?>,
    ) {
        with(staff)
        with(csrfToken())
        header("Idempotency-Key", UUID.randomUUID())
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(body)
    }

    private fun id(result: ResultActionsDsl): UUID = UUID.fromString(JsonPath.read(result.andReturn().response.contentAsString, "$.id"))

    companion object {
        const val QUALITY = "/api/v1/quality"
        const val MATERIALS = "$QUALITY/qc-materials"
        const val TARGETS = "$QUALITY/qc-targets"
        const val RUNS = "$QUALITY/qc-runs"
        const val CONTROL_IDS = "$QUALITY/qc-control-ids"
        const val READINGS = "$QUALITY/qc-readings"
        const val VIOLATIONS = "$QUALITY/qc-violations"
        const val RULE_SETS = "$QUALITY/qc-rule-sets"
        const val REQUIREMENT = "$QUALITY/qc-requirement"
        const val LEVEY_JENNINGS = "$QUALITY/levey-jennings"
        const val CORRECTIVE_ACTION = "Recalibrated haemoglobin, then ran both levels again"
    }
}
