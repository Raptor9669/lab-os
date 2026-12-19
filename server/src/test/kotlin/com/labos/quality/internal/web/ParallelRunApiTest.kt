package com.labos.quality.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.ResultsLab
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestResults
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
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/**
 * The parallel-run comparison (ADR-094): the old LIS's export, keyed by Lab OS's sample IDs,
 * compared with Lab OS's values, and each difference explained once. Invented patients and values,
 * placeholder ranges.
 */
@IntegrationTest
internal class ParallelRunApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val mapper: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-QUAL-011")
        fun `a comparison keeps every difference between the old LIS's export and Lab OS, sample by sample`() {
            val (lab, validated, pending) = parallelRun()
            val manager = labs.staff(lab.tenant, StandardRole.QUALITY_MANAGER)

            compare(labs.staff(lab.tenant, StandardRole.SIGNATORY), "$HEADER\n$validated,CBC,HB,13.1,,,,").andExpect {
                status { isForbidden() }
            }
            compare(
                manager,
                """
                $HEADER
                12345,CBC,HB,13.1,,X,15,12
                $validated,CBC,HB,,,,,
                $validated,CBC,HB,13.1,,,,
                $validated,cbc,hb,13.1,,,,
                """.trimIndent(),
            )
                .andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("QUALITY_PARALLEL_RUN_INVALID") }
                    jsonPath("$.errors[*].field") {
                        value(
                            contains("rows[2].sample_id", "rows[2].flag", "rows[2].range_high", "rows[3].value", "rows[5].parameter_code"),
                        )
                    }
                    jsonPath("$.errors[*].code") { value(contains("Format", "Format", "Range", "Required", "Duplicate")) }
                }

            val run =
                compare(
                    manager,
                    """
                    $HEADER
                    $validated,CBC,HB,13.10,g/dL,normal,12,15.5
                    $validated,CBC,TLC,7.6,10*3/uL,,,
                    $pending,ABO,ABO,O positive,,,,
                    $UNKNOWN,CBC,HB,12.0,,,,
                    $validated,cbc,XX,1,,,,
                    """.trimIndent(),
                )
            run.andExpect {
                status { isCreated() }
                jsonPath("$.rows") { value(5) }
                jsonPath("$.samples") { value(3) }
                jsonPath("$.matched") { value(1) }
                jsonPath("$.differences") { value(4) }
                jsonPath("$.unexplained") { value(4) }
            }
            mvc.get("$RUNS/${run.id()}") { with(manager) }.andExpect {
                status { isOk() }
                jsonPath("$.differences[*].kind") { value(contains("value", "not-in-lab-os", "not-in-lab-os", "not-validated")) }
                jsonPath("$.differences[*].sampleId") { value(contains(validated, UNKNOWN, validated, pending)) }
                jsonPath("$.differences[0].parameterCode") { value("TLC") }
                jsonPath("$.differences[0].earlier") { value("7.6") }
                jsonPath("$.differences[0].labOs") { value("7.50") }
                jsonPath("$.differences[2].parameterCode") { value("XX") }
                jsonPath("$.differences[3].parameterCode") { doesNotExist() }
                jsonPath("$.more") { value(false) }
            }
            labs.audited(lab.tenant, "quality.parallel-run") shouldContainExactly listOf("quality.parallel-run.compared")
        }

        @Test
        @Verifies("REQ-QUAL-012")
        fun `each difference is explained once, and the comparison shows how many are left`() {
            val (lab, validated, _) = parallelRun()
            val manager = labs.staff(lab.tenant, StandardRole.QUALITY_MANAGER)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val run = compare(manager, "$HEADER\n$validated,CBC,HB,13.2,,,,\n$validated,CBC,TLC,7.6,,,,").id()
            val differences = JsonPath.read<List<String>>(details(signatory, run), "$.differences[*].id")

            explain(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), run, differences[0], "Rounding").andExpect {
                status { isForbidden() }
            }
            explain(signatory, run, differences[0], "  ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("QUALITY_EXPLANATION_INVALID") }
                jsonPath("$.errors[0].code") { value("Required") }
            }
            explain(signatory, run, differences[0], "x".repeat(501)).andExpect { jsonPath("$.errors[0].code") { value("Size") } }
            explain(signatory, run, differences[0], " The old LIS rounds haemoglobin up ").andExpect {
                status { isOk() }
                jsonPath("$.explanation") { value("The old LIS rounds haemoglobin up") }
                jsonPath("$.explainedAt") { exists() }
            }
            explain(manager, run, differences[0], "Again").andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("QUALITY_DIFFERENCE_EXPLAINED") }
            }
            explain(manager, run, UUID.randomUUID(), "Unknown").andExpect { status { isNotFound() } }

            mvc.get("$RUNS/$run?unexplained=true") { with(manager) }.andExpect {
                jsonPath("$.run.unexplained") { value(1) }
                jsonPath("$.differences[*].id") { value(contains(differences[1])) }
            }
            mvc.get("$RUNS/$run") { with(manager) }.andExpect {
                jsonPath("$.differences[0].explainedBy") { exists() }
            }
            mvc.get(RUNS) { with(manager) }.andExpect {
                status { isOk() }
                jsonPath("$.items[0].unexplained") { value(1) }
                jsonPath("$.items[0].createdBy") { exists() }
            }
            labs.audited(lab.tenant, "quality.parallel-run") shouldContainExactly
                listOf("quality.parallel-run.compared", "quality.parallel-run.difference-explained")
        }

        /** A lab with a validated blood count on one sample, HB 13.1 and TLC 7.50, and a blood group on another not yet validated. */
        private fun parallelRun(): Triple<ResultsLab, String, String> {
            val lab = results.lab()
            val patient = labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK))
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc, patient = patient)
            val test = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            results.enter(lab.bench, test, "HB", version = 1, value = "13.1").andExpect { status { isOk() } }
            results.enter(lab.bench, test, "TLC", version = 2, value = "7.5").andExpect { status { isOk() } }
            results.validate(lab.bench, test, version = 3).andExpect { status { isOk() } }
            val pending = instruments.acceptedSample(lab.tenant, lab.abo, patient = patient)
            results.await(lab.bench, pending.sampleId, count = 1)
            return Triple(lab, tube.sampleId, pending.sampleId)
        }

        private fun compare(
            staff: RequestPostProcessor,
            csv: String,
        ): ResultActionsDsl =
            mvc.post(RUNS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = mapper.writeValueAsString(mapOf("csv" to csv))
            }

        private fun explain(
            staff: RequestPostProcessor,
            run: UUID,
            difference: Any,
            explanation: String,
        ): ResultActionsDsl =
            mvc.put("$RUNS/$run/differences/$difference/explanation") {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = mapper.writeValueAsString(mapOf("explanation" to explanation))
            }

        private fun details(
            staff: RequestPostProcessor,
            run: UUID,
        ): String = mvc.get("$RUNS/$run") { with(staff) }.andReturn().response.contentAsString

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val RUNS = "/api/v1/quality/parallel-runs"
            const val HEADER = "sample_id,test_code,parameter_code,value,unit,flag,range_low,range_high"
            const val UNKNOWN = "0000999993"
        }
    }
