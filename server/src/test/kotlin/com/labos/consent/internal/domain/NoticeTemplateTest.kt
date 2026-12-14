package com.labos.consent.internal.domain

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

@Verifies("REQ-CONS-002")
class NoticeTemplateTest {
    private val details = NoticeDetails.of("Demo Diagnostics", "12 Fixture Road, Pune", "privacy@demo.example", "+91 20 5550 0100")

    @Test
    fun `publishing fills every placeholder in every language`() {
        val rendered = template().render(details)

        rendered.map { it.language } shouldContainExactly listOf("en", "hi")
        rendered[0].introduction.single() shouldBe "Demo Diagnostics, 12 Fixture Road, Pune, uses your data."
        rendered[1].sections.single().paragraphs.single() shouldBe "privacy@demo.example पर लिखें या +91 20 5550 0100 पर फ़ोन करें।"
        rendered.flatMap { it.strings().toList() }.none { '{' in it } shouldBe true
    }

    @Test
    fun `a lab's details are inserted as they are, never read as placeholders`() {
        val sneaky = NoticeDetails.of("Lab {contactEmail}", "Pune", "privacy@demo.example", "020 5550 0100")

        template().render(sneaky)[0].introduction.single() shouldBe "Lab {contactEmail}, Pune, uses your data."
    }

    @Test
    fun `a placeholder that isn't known, or a stray brace, is a problem`() {
        NoticePlaceholders.problemsIn("Write to {contactEmail}.") shouldBe emptyList()
        NoticePlaceholders.problemsIn("Write to {email} or {contactPhone") shouldContainExactlyInAnyOrder
            listOf("unknown placeholder {email}", "a brace that is not part of a placeholder")
    }

    @Test
    fun `every language lists the template's purposes, each language once`() {
        val english = text("en")

        shouldThrow<IllegalArgumentException> { template(texts = listOf(english, english)) }
        shouldThrow<IllegalArgumentException> { template(texts = listOf(english.copy(purposes = emptyList()))) }
    }

    private fun template(texts: List<NoticeText> = listOf(text("en"), text("hi"))) =
        NoticeTemplate("patient", 1, NoticeApproval("Nobody: test text", LocalDate.of(2026, 12, 14), "None"), listOf("testing"), texts)

    private fun text(language: String) =
        NoticeText(
            language = language,
            title = if (language == "en") "Privacy notice" else "गोपनीयता सूचना",
            introduction = listOf("{fiduciaryName}, {fiduciaryAddress}, uses your data."),
            purposes = listOf(NoticePurposeText("testing", "Testing", listOf("To test your samples."), listOf("Your name"))),
            sections = listOf(NoticeSection("Withdrawing", listOf("{contactEmail} पर लिखें या {contactPhone} पर फ़ोन करें।"))),
        )
}
