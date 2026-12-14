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
}
