package com.labos.consent.internal.files

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.core.io.ByteArrayResource
import java.time.LocalDate

@Verifies("REQ-CONS-001")
class NoticeTemplateFileTest {
    @Test
    fun `a template is read in its own order, with each piece of text on one line`() {
        val template = NoticeTemplateFile.read(file(VALID))

        template.id shouldBe "patient"
        template.version shouldBe 1
        template.approval.approvedOn shouldBe LocalDate.of(2026, 12, 14)
        template.languages shouldContainExactly listOf("hi", "en")
        template.purposes shouldContainExactly listOf("testing-and-reporting", "report-by-sms")
        val english = template.texts.single { it.language == "en" }
        english.introduction.single() shouldBe "{fiduciaryName} uses your personal data as this notice describes."
        english.purposes.map { it.code } shouldContainExactly template.purposes
        english.purposes.first().data shouldContainExactly listOf("Your name, age and sex", "Your test results")
    }

    @Test
    fun `every problem in a template is named, with where it is`() {
        val broken =
            VALID
                .replace("{fiduciaryName}  uses", "{labName}  uses")
                .replace("Write to {contactEmail}", "Write to {contactEmail")
                .replace("      report-by-sms:\n        title: एसएमएस", "      reminders:\n        title: एसएमएस")
                .replace("title: Reports by SMS", "title: \"  \"")
                .replace("  hi:\n", "  hindi:\n")

        val problems = shouldThrow<IllegalStateException> { NoticeTemplateFile.read(file(broken)) }.message

        problems shouldContain "text.en.introduction[0] has unknown placeholder {labName}"
        problems shouldContain "text.en.sections[0].paragraphs[0] has a brace that is not part of a placeholder"
        problems shouldContain "text.hindi: the language must be an ISO 639 code"
        problems shouldContain "text.hindi.purposes is missing report-by-sms"
        problems shouldContain "text.hindi.purposes.reminders is not one of the template's purposes"
        problems shouldContain "text.en.purposes.report-by-sms.title is blank"
    }

    @Test
    fun `every language has sections, as many as the others`() {
        val hindiSections =
            """
            |    sections:
            |      - heading: अपनी सहमति वापस लेना
            |        paragraphs: ["{contactEmail} पर लिखें या {contactPhone} पर फ़ोन करें।"]
            |
            """.trimMargin()

        val problems =
            shouldThrow<IllegalStateException> {
                NoticeTemplateFile.read(file(VALID.replace(hindiSections, "    sections: []\n")))
            }.message

        problems shouldContain "text.hi.sections is empty"
        problems shouldContain "every language must have the same number of sections"
    }

    @Test
    fun `a template with a missing or unknown key can't be read`() {
        shouldThrow<IllegalStateException> { NoticeTemplateFile.read(file(VALID.replace("version: 1\n", ""))) }.message shouldContain
            "can't be read"
        shouldThrow<IllegalStateException> { NoticeTemplateFile.read(file(VALID.replace("version: 1\n", "version: 1\nlanguage: en\n"))) }
            .message shouldContain "can't be read"
    }

    @Test
    fun `two files may not hold the same version of a template`() {
        shouldThrow<IllegalStateException> { NoticeTemplateFile.readAll(listOf(file(VALID), file(VALID))) }.message shouldContain
            "patient v1"
    }

    private fun file(yaml: String) = ByteArrayResource(yaml.toByteArray(), "patient/1.yaml")

    private companion object {
        val VALID =
            """
            template: patient
            version: 1
            approval:
              approvedBy: "Nobody: test text"
              approvedOn: 2026-12-14
              reference: None
            purposes:
              - testing-and-reporting
              - report-by-sms
            text:
              hi:
                title: गोपनीयता सूचना
                introduction:
                  - "{fiduciaryName} आपके व्यक्तिगत डेटा का उपयोग इस सूचना के अनुसार करता है।"
                purposes:
                  testing-and-reporting:
                    title: जाँच और रिपोर्ट
                    description: [आपके नमूनों की जाँच।]
                    data: ["आपका नाम, आयु और लिंग", आपकी जाँच के परिणाम]
                  report-by-sms:
                    title: एसएमएस से रिपोर्ट
                    description: [रिपोर्ट तैयार होने पर एसएमएस।]
                    data: [आपका मोबाइल नंबर]
                sections:
                  - heading: अपनी सहमति वापस लेना
                    paragraphs: ["{contactEmail} पर लिखें या {contactPhone} पर फ़ोन करें।"]
              en:
                title: Privacy notice
                introduction:
                  - >-
                    {fiduciaryName}  uses your personal data
                    as this notice describes.
                purposes:
                  testing-and-reporting:
                    title: Testing and reporting
                    description: [To test your samples.]
                    data: ["Your name, age and sex", Your test results]
                  report-by-sms:
                    title: Reports by SMS
                    description: [To tell you by SMS when your report is ready.]
                    data: [Your mobile number]
                sections:
                  - heading: Withdrawing your consent
                    paragraphs: ["Write to {contactEmail} or call {contactPhone}."]
            """.trimIndent() + "\n"
    }
}
