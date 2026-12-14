package com.labos.consent.internal.files

import com.labos.consent.internal.domain.BoardTexts
import com.labos.consent.internal.domain.BreachTemplateKind
import com.labos.consent.internal.domain.PatientsTexts
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.ClassPathResource

/** The breach notice templates counsel approves: every text for every code, and only the placeholders each may use (ADR-034). */
@Verifies("REQ-CONS-009")
class BreachNoticeTemplateFileTest {
    @Test
    fun `the patients' template comes in each of its languages, in order, and the Board's in English`() {
        val patients = BreachNoticeTemplateFile.read(ClassPathResource(PATIENTS))
        val board = BreachNoticeTemplateFile.read(ClassPathResource(BOARD))

        patients.kind shouldBe BreachTemplateKind.PATIENTS
        patients.texts.keys.toList() shouldContainExactly listOf("en", "hi")
        patients.texts.getValue("en").shouldBeInstanceOf<PatientsTexts>().codes.step.keys
            .toList() shouldContainExactly
            listOf("beware_calls", "keep_codes", "check_reports", "tell_lab")
        board.kind shouldBe BreachTemplateKind.BOARD
        board.texts.getValue("en").shouldBeInstanceOf<BoardTexts>().headings.remedial shouldBe "Measures to prevent it happening again"
        BreachNoticeTemplateFile.readAll(listOf(ClassPathResource(BOARD), ClassPathResource(PATIENTS))).map { it.kind } shouldContainExactly
            listOf(BreachTemplateKind.PATIENTS, BreachTemplateKind.BOARD)
    }

    @Test
    fun `every problem in a template is named, with where it is`() {
        val broken =
            text(PATIENTS)
                .replace("        malware: Malicious software affected our systems.\n", "")
                .replace("        tell_lab: Tell us if you notice anything unusual.\n", "        tell_police: Tell the police.\n")
                .replace("{fiduciaryName} is telling you", "{fiduciaryAddress} is telling you")
                .replace("It began on {from}.", "It began on {from.")
                .replace("    happened: What happened", "    happened: \" \"")

        val problems = shouldThrow<IllegalStateException> { BreachNoticeTemplateFile.read(resource(broken)) }.message

        problems shouldContain "text.en.codes.kind is missing malware"
        problems shouldContain "text.en.codes.step is missing tell_lab"
        problems shouldContain "text.en.codes.step.tell_police is not a code"
        problems shouldContain "text.en.introduction can't use the placeholder {fiduciaryAddress}"
        problems shouldContain "text.en.timing.since has a brace that is not part of a placeholder"
        problems shouldContain "text.en.happened is blank"
    }

    @Test
    fun `the Board's template says nothing of steps, which are for patients, and English is always there`() {
        val broken =
            text(BOARD).lines().flatMap { line ->
                when (line) {
                    "      measure:" -> listOf("      step:", "        tell_lab: Tell the lab.", line)
                    "  en:" -> listOf("  hi:")
                    else -> listOf(line)
                }
            }.joinToString("\n")

        val problems = shouldThrow<IllegalStateException> { BreachNoticeTemplateFile.read(resource(broken)) }.message

        problems shouldContain "text has no en"
        problems shouldContain "text.hi.codes.step is for patients only"
    }

    @Test
    fun `a template with a text it doesn't know, or of an unknown kind, can't be read`() {
        shouldThrow<IllegalStateException> {
            BreachNoticeTemplateFile.read(resource(text(PATIENTS).replace("    happened:", "    whatHappened:")))
        }.message shouldContain "can't be read"
        shouldThrow<IllegalStateException> {
            BreachNoticeTemplateFile.read(resource(text(BOARD).replace("template: board", "template: regulator")))
        }.message shouldContain "template must be patients or board, not regulator"
        shouldThrow<IllegalStateException> {
            BreachNoticeTemplateFile.readAll(listOf(ClassPathResource(BOARD), resource(text(BOARD))))
        }.message shouldContain "board v1"
    }

    private fun text(path: String): String = ClassPathResource(path).getContentAsString(Charsets.UTF_8)

    private fun resource(text: String) = ByteArrayResource(text.toByteArray(), "a breach notice template")

    private companion object {
        const val PATIENTS = "consent/test-breach-notices/patients/1.yaml"
        const val BOARD = "consent/test-breach-notices/board/1.yaml"
    }
}
