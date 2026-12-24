package com.labos.reporting.internal.domain

import com.labos.reporting.internal.domain.PatientResults.Standing
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** What the patient's page draws from a signed report (ADR-158). Invented values and ranges: not a medical reference. */
class PatientResultsTest {
    @ParameterizedTest
    @CsvSource(
        "14.0, 12.0–16.0, '', WITHIN, 50",
        "12.0, 12.0–16.0, '', WITHIN, 25",
        "16.0, 12.0–16.0, '', WITHIN, 75",
        "10.4, 12.0–16.0, L, BELOW, 5",
        "0.5, 12.0–16.0, LL, BELOW_CRITICAL, 2",
        "90, 12.0–16.0, HH, ABOVE_CRITICAL, 98",
        "4.0, ≤ 5.0, '', WITHIN,",
        "6.0, ≤ 5.0, H, ABOVE,",
        "50, ≥ 40, '', WITHIN,",
    )
    @Verifies("REQ-REPT-046")
    fun `a number stands where the report marks it, on a bar when it has both limits`(
        value: String,
        range: String,
        flag: String,
        standing: Standing,
        position: Int?,
    ) {
        val line = only(line(value, range, flag))

        line.standing shouldBe standing
        line.position shouldBe position
    }

    @ParameterizedTest
    @CsvSource("<0.5, 1.0–2.0", "Not detected, ''", "14.0, ''", "14.0, 16.0–12.0", "1.2e3, 1.0–2.0")
    @Verifies("REQ-REPT-046")
    fun `nothing is said of a value the report didn't compare with a range`(
        value: String,
        range: String,
    ) {
        val line = only(line(value, range, flag = ""))

        line.standing shouldBe null
        line.position shouldBe null
    }

    @Test
    @Verifies("REQ-REPT-046")
    fun `earlier values are shown oldest first, with a line by date through them`() {
        val line = only(line("14.0", "12.0–16.0", "", earlier = listOf("13.0", "12.0 L")), earlier = listOf("11-12-2026", "01-12-2026"))

        line.history.map { it.date to it.value } shouldBe
            listOf("01-12-2026" to "12.0 L", "11-12-2026" to "13.0", "21-12-2026" to "14.0")
        line.trend shouldBe "3,27 50,15 97,3"
    }

    @Test
    @Verifies("REQ-REPT-046")
    fun `values that don't make a line are only listed, and one without earlier values has no history`() {
        only(line("14.0", "", "", earlier = listOf("<5")), earlier = listOf("01-12-2026")).let {
            it.history.size shouldBe 2
            it.trend shouldBe null
        }
        only(line("14.0", "", "", earlier = listOf("13.0")), earlier = listOf("21-12-2026")).trend shouldBe null
        only(line("14.0", "", "", earlier = listOf("")), earlier = listOf("01-12-2026")).history.shouldBeEmpty()
        only(line("5.0", "", "", earlier = listOf("5.0")), earlier = listOf("11-12-2026")).trend shouldBe "3,15 97,15"
    }

    private fun only(
        line: ReportModel.Line,
        earlier: List<String> = emptyList(),
    ): PatientResults.Line =
        PatientResults
            .of(
                ReportModel(
                    template = ReportTemplate.GENERAL,
                    lab = ReportModel.Lab("Fixture Lab", null, "Main", emptyList(), null),
                    patient = ReportModel.Patient("Fixture Patient", "P-000001", "33 years", "Female", "MAIN-2612-0001"),
                    tests =
                        listOf(
                            ReportModel.Test(
                                name = "Fixture test",
                                method = null,
                                sample = "Blood",
                                sampleId = "FX0001",
                                collectedAt = "21-12-2026 09:00",
                                receivedAt = "21-12-2026 09:30",
                                lines = listOf(line),
                                earlier = earlier,
                            ),
                        ),
                    pending = emptyList(),
                    preview = false,
                ),
            ).tests
            .single()
            .lines
            .single()

    private fun line(
        value: String,
        range: String,
        flag: String,
        earlier: List<String> = emptyList(),
    ) = ReportModel.Line("Fixture value", value, "g/dL", range, flag, earlier = earlier)
}
