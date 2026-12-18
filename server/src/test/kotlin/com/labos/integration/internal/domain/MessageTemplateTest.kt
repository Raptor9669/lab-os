package com.labos.integration.internal.domain

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

@Verifies("REQ-INTG-001")
internal class MessageTemplateTest {
    private val template =
        MessageTemplate(
            key = "test.greeting",
            parameters = setOf("name", "code"),
            texts = mapOf("en" to "Hello {name}, your code is {code}.", "hi" to "नमस्ते {name}, आपका कोड {code} है।"),
        )

    @Test
    fun `fills in each placeholder once, in the patient's language or else English`() {
        val values = mapOf("name" to "{code}", "code" to "123456")

        template.render("hi", values) shouldBe "नमस्ते {code}, आपका कोड 123456 है।"
        template.render("ta", values) shouldBe "Hello {code}, your code is 123456."
        template.languageFor("ta") shouldBe "en"
    }

    @Test
    fun `refuses values that aren't exactly its parameters, or don't fit a template variable`() {
        shouldThrow<IllegalArgumentException> { template.check(mapOf("name" to "Asha")) }.message shouldContain
            "takes [code, name], not [name]"
        shouldThrow<IllegalArgumentException> { template.check(mapOf("name" to "Asha", "code" to "1", "extra" to "x")) }
        shouldThrow<IllegalArgumentException> { template.check(mapOf("name" to "A".repeat(31), "code" to "1")) }
        shouldThrow<IllegalArgumentException> { template.check(mapOf("name" to "Two\nlines", "code" to "1")) }
        shouldThrow<IllegalArgumentException> { template.check(mapOf("name" to " ", "code" to "1")) }
        template.check(mapOf("name" to "A".repeat(30), "code" to "1"))
    }

    @Test
    fun `a link is a web address of up to three template variables, as DLT registers links`() {
        val invitation = MessageTemplate("test.invite", setOf("link"), mapOf("en" to "Open {link}"), links = setOf("link"))
        val link = "https://patient.example.invalid/c/" + "A".repeat(43)

        invitation.check(mapOf("link" to link))
        invitation.check(mapOf("link" to "https://p.example.invalid/" + "a".repeat(64)))
        shouldThrow<IllegalArgumentException> { invitation.check(mapOf("link" to "https://p.example.invalid/" + "a".repeat(65))) }
        listOf("javascript:alert(1)", "https://p.example.invalid/a b", "https://p.example.invalid/?x=1", "p.example.invalid/c").forEach {
            shouldThrow<IllegalArgumentException> { invitation.check(mapOf("link" to it)) }
        }
        shouldThrow<IllegalArgumentException> { MessageTemplate("test.x", setOf("a"), mapOf("en" to "{a}"), links = setOf("b")) }
    }

    @Test
    fun `finds every way a text can disagree with its parameters`() {
        MessageTemplate.problemsIn("Hi {nme}, {code} } {", setOf("name", "code")) shouldContainExactly
            listOf("unknown placeholder {nme}", "no placeholder for parameter name", "a brace that is not part of a placeholder")
        MessageTemplate.problemsIn(" ", emptySet()) shouldContainExactly listOf("empty")
        shouldThrow<IllegalArgumentException> { MessageTemplate("test.x", setOf("a"), mapOf("hi" to "{a}")) }.message shouldContain
            "has no English text"
    }

    @Test
    @Verifies("REQ-INTG-004")
    fun `an email's subject is in the patient's language, and needs the lab's name to send from`() {
        val email =
            MessageTemplate(
                key = "test.ready",
                parameters = setOf("labName", "link"),
                texts = mapOf("en" to "Your report from {labName}: {link}", "hi" to "{labName} से आपकी रिपोर्ट: {link}"),
                links = setOf("link"),
                subjects = mapOf("en" to "Your report from {labName}", "hi" to "{labName} से आपकी रिपोर्ट"),
            )
        val values = mapOf("labName" to "Test Lab", "link" to "https://patient.example.invalid/d/abc")

        email.byEmail shouldBe true
        template.byEmail shouldBe false
        email.subject("hi", values) shouldBe "Test Lab से आपकी रिपोर्ट"
        email.subject("ta", values) shouldBe "Your report from Test Lab"
        shouldThrow<IllegalStateException> { template.subject("en", mapOf("name" to "A", "code" to "1")) }

        MessageTemplate.subjectProblemsIn(mapOf("en" to "Ready"), setOf("link"), setOf("en")) shouldContainExactly
            listOf("an email needs the parameter labName to send from")
        MessageTemplate.subjectProblemsIn(mapOf("en" to "From {lab}"), setOf("labName"), setOf("en", "hi")) shouldContainExactly
            listOf("subject.hi is missing", "subject.en: unknown placeholder {lab}")
        MessageTemplate.subjectProblemsIn(mapOf("en" to "A".repeat(121)), setOf("labName"), setOf("en")) shouldContainExactly
            listOf("subject.en must be one line of 1 to 120 characters")
        MessageTemplate.subjectProblemsIn(emptyMap(), setOf("code"), setOf("en")) shouldBe emptyList()
    }
}
