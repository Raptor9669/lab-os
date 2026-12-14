package com.labos.integration.internal.files

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.ClassPathResource

@Verifies("REQ-INTG-001")
internal class MessageTemplateFileTest {
    @Test
    fun `the templates the server ships are valid, in English and Hindi`() {
        val templates = MessageTemplateFile.read(ClassPathResource("integration/message-templates.yaml"))

        templates.map { it.key } shouldContainAll listOf("consent.mobile-check", "consent.receipt")
        templates.forEach { it.texts.keys shouldBe setOf("en", "hi") }
    }

    @Test
    fun `names every problem in a file`() {
        val file =
            """
            |templates:
            |  - key: Consent
            |    parameters: [code, code, Lab]
            |    text:
            |      hi: "{code} {Lab} {other}"
            |  - key: test.twice
            |    parameters: []
            |    text: { en: "One" }
            |  - key: test.twice
            |    parameters: []
            |    text: { en: "Two", english: "Two" }
            """.trimMargin()

        val problems = shouldThrow<IllegalStateException> { MessageTemplateFile.read(resource(file)) }.message

        problems shouldContain "test.twice appears more than once"
        problems shouldContain "Consent: the key must be a module, a dot, then a name"
        problems shouldContain "Consent: parameter Lab must be letters and digits, starting with a lower-case letter"
        problems shouldContain "Consent: a parameter is listed twice"
        problems shouldContain "Consent: text.en is missing"
        problems shouldContain "Consent: text.hi: unknown placeholder {other}"
        problems shouldContain "test.twice: english is not a language code"
    }

    @Test
    fun `refuses a file it can't read`() {
        val file =
            """
            |templates:
            |  - key: test.x
            |    colour: red
            """.trimMargin()

        shouldThrow<IllegalStateException> { MessageTemplateFile.read(resource(file)) }.message shouldContain "can't be read"
    }

    private fun resource(text: String) =
        object : ByteArrayResource(text.toByteArray()) {
            override fun getDescription() = "test file"
        }
}
