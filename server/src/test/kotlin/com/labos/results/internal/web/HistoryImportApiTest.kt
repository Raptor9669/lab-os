package com.labos.results.internal.web

import com.labos.platform.IST
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestCatalog
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.csrfToken
import com.labos.test.golden.RenderedPdf
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.string.shouldContain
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
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Migrating a lab's earlier results (ADR-093): the lab admin imports its old LIS's results, which
 * delta checks and the report's earlier results then read. Invented patients and values,
 * placeholder ranges and rules: not clinical content.
 */
@IntegrationTest
internal class HistoryImportApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val reports: TestReports,
        private val mapper: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-RSLT-017")
        fun `earlier results with any invalid row import nothing, and each wrong row and column is named`() {
            val lab = results.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK), labReference = "OLD-0001")
            val week = ago(days = 7)
            val problems =
                listOf(
                    "rows[2].range_high" to "Range",
                    "rows[3].lab_reference" to "Unknown",
                    "rows[3].source_reference" to "Format",
                    "rows[3].collected_at" to "Range",
                    "rows[3].parameter_code" to "Unknown",
                    "rows[4].flag" to "Format",
                    "rows[4].unit" to "Unit",
                    "rows[4].value" to "Format",
                    "rows[5].unit" to "Unit",
                    "rows[5].range_low" to "Unit",
                    "rows[6].collected_at" to "Format",
                    "rows[6].test_code" to "Unknown",
                )
            import(
                admin,
                """
                $HEADER
                OLD-0001,ACC-1,$week,CBC,HB,11.2,g/dL,L,15.5,12
                OLD-0002,ACC 2,${ago(days = -1)},CBC,XX,11.2,g/dL,,,
                OLD-0001,ACC-3,$week,CBC,HB,eleven,mmol/L,X,,
                OLD-0001,ACC-4,$week,ABO,ABO,Q positive,g/dL,,1,
                OLD-0001,ACC-5,2026/12/01,NOPE,HB,1,,,,
                """.trimIndent(),
            ).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("RESULTS_HISTORY_IMPORT_INVALID") }
                jsonPath("$.errors[*].field") { value(contains(*problems.map { it.first }.toTypedArray())) }
                jsonPath("$.errors[*].code") { value(contains(*problems.map { it.second }.toTypedArray())) }
            }
            import(admin, "$HEADER\nOLD-0001,ACC-1,$week,CBC,HB,11.2,g/dL,L,,\nOLD-0001,ACC-1,$week,cbc,hb,11.3,g/dL,,,").andExpect {
                jsonPath("$.errors[0].field") { value("rows[3].source_reference") }
                jsonPath("$.errors[0].code") { value("Duplicate") }
            }
            labs.audited(lab.tenant, "results.history") shouldContainExactly emptyList()
        }

        @Test
        @Verifies("REQ-RSLT-017")
        fun `the lab admin imports earlier results, and importing them again adds nothing`() {
            val lab = results.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK), labReference = "OLD-0001")
            val week = ago(days = 7)
            val header = HEADER
            import(lab.bench, "$header\nOLD-0001,ACC-1,$week,CBC,HB,11.2,g/dL,L,12,15.5").andExpect { status { isForbidden() } }

            // A lab reference in any case, and text as the earlier system gave it.
            val file =
                """
                $header
                OLD-0001,ACC-1,$week,CBC,HB,11.2,g/dL,L,12,15.5
                old-0001,ACC-1,$week,CBC,TLC,6.10,10*3/uL,N,,
                OLD-0001,ACC-1,$week,ABO,ABO,O positive,,,,
                """.trimIndent()
            import(admin, file).andExpect {
                status { isOk() }
                jsonPath("$.rows") { value(3) }
                jsonPath("$.added") { value(3) }
                jsonPath("$.known") { value(0) }
            }
            import(admin, "$file\nOLD-0001,ACC-2,${ago(days = 3)},CBC,HB,11.6,g/dL,,,").andExpect {
                status { isOk() }
                jsonPath("$.added") { value(1) }
                jsonPath("$.known") { value(3) }
            }
            mvc.get(IMPORTS) { with(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].added") { value(contains(1, 3)) }
                jsonPath("$.items[0].importedBy") { exists() }
            }
            labs.audited(lab.tenant, "results.history") shouldContainExactly listOf("results.history.imported", "results.history.imported")
        }

        @Test
        @Verifies("REQ-RSLT-018")
        fun `delta checks and the report's earlier results include the migrated results`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val delta = labs.pricedTest(lab.tenant, "DLT", PRICE, parameters = TestCatalog.DELTA_HAEMOGLOBIN)
            val patient = labs.patient(desk, labReference = "OLD-0002")
            val header = "lab_reference,source_reference,collected_at,test_code,parameter_code,value,unit,flag"
            import(
                admin,
                """
                $header
                OLD-0002,ACC-10,${ago(days = 20)},DLT,HB,9.0,g/dL,L
                OLD-0002,ACC-11,${ago(days = 10)},DLT,HB,13.0,g/dL,N
                OLD-0002,ACC-12,${ago(days = 40)},CBC,HB,10.9,g/dL,L
                OLD-0002,ACC-12,${ago(days = 40)},CBC,TLC,5.40,10*3/uL,N
                """.trimIndent(),
            ).andExpect { status { isOk() } }

            // The latest migrated value within the rule's 30 days is the one compared with.
            val tube = instruments.acceptedSample(lab.tenant, delta, patient = patient)
            val test = results.await(lab.bench, tube.sampleId, count = 1).getValue("DLT")
            results.enter(lab.bench, test, "HB", version = 1, value = "9.5").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.delta.previousValue") { value("13.0") }
                jsonPath("$.results[0].value.delta.previousMigrated") { value(true) }
                jsonPath("$.results[0].value.delta.failed") { value(true) }
            }

            mvc
                .put(SETTINGS) {
                    with(admin)
                    with(csrfToken())
                    header("If-Match", "\"0\"")
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"earlierResults":2}"""
                }.andExpect { status { isOk() } }
            val report = reports.ready(lab, patient)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val pdf = mvc.get("$REPORTS/${report.id}/preview") { with(signatory) }.andReturn().response.contentAsByteArray
            RenderedPdf.of(pdf).text.let {
                it shouldContain "Reference interval Earlier"
                it shouldContain "13.1 g/dL 12.0–15.5 10.9 L"
                it shouldContain "7.50"
                it shouldContain "5.40"
            }
        }

        private fun import(
            staff: RequestPostProcessor,
            csv: String,
        ): ResultActionsDsl =
            mvc.post(IMPORTS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = mapper.writeValueAsString(mapOf("csv" to csv))
            }

        /** The time [days] ago in India, as an export gives it. */
        private fun ago(days: Long): String =
            ZonedDateTime.ofInstant(Instant.now().minus(days, ChronoUnit.DAYS), IST).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

        private companion object {
            const val HEADER = "lab_reference,source_reference,collected_at,test_code,parameter_code,value,unit,flag,range_low,range_high"
            const val IMPORTS = "/api/v1/results/history-imports"
            const val SETTINGS = "/api/v1/reporting/report-settings"
            const val REPORTS = "/api/v1/reporting/reports"
            const val PRICE = 20_000L
        }
    }
