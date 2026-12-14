package com.labos.catalog.internal.domain

import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

@Verifies("REQ-CATL-002")
class TestNameMatcherTest {
    private val matcher =
        TestNameMatcher(
            listOf(
                base("HBA1C", "Glycated haemoglobin (HbA1c)", "HbA1c", "Glycosylated haemoglobin"),
                base("GLU-R", "Glucose random", "Random blood sugar", "Sugar"),
                base("GLU-F", "Glucose fasting", "Fasting blood sugar", "Sugar"),
            ),
        )

    @Test
    fun `a name or synonym is suggested whatever its case, spacing and punctuation`() {
        matcher.suggest("GLYCATED HAEMOGLOBIN - HbA1c") shouldBe "HBA1C"
        matcher.suggest("  hba1c ") shouldBe "HBA1C"
        matcher.suggest("Random Blood-Sugar") shouldBe "GLU-R"
    }

    @Test
    fun `nothing is suggested for a name that is only alike, or that several base tests have`() {
        matcher.suggest("Glycated haemoglobin") shouldBe null
        matcher.suggest("Blood sugar random") shouldBe null
        matcher.suggest("Sugar") shouldBe null
        matcher.suggest("") shouldBe null
    }

    private fun base(
        code: String,
        name: String,
        vararg synonyms: String,
    ) = BaseTest(
        code,
        "2026.12.1",
        name,
        "4548-4",
        "%",
        "119297000",
        "Blood specimen",
        emptyList(),
        synonyms.toList(),
        "Test",
        "Test",
        LocalDate.EPOCH,
    )
}
