package com.labos.consent.internal.domain

import com.labos.identity.BornBetween
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.time.LocalDate

@Verifies("REQ-CONS-013")
internal class GuardianTest {
    private val day = LocalDate.of(2026, 12, 22)

    @Test
    fun `a patient is a child until the day they complete eighteen years, going by the latest they may have been born`() {
        Guardian.neededFor(BornBetween.on(LocalDate.of(2008, 12, 23)), day) shouldBe true
        Guardian.neededFor(BornBetween.on(LocalDate.of(2008, 12, 22)), day) shouldBe false
        Guardian.neededFor(BornBetween(LocalDate.of(2008, 1, 1), LocalDate.of(2008, 12, 31)), day) shouldBe true
        Guardian.neededFor(BornBetween(LocalDate.of(2007, 1, 1), LocalDate.of(2007, 12, 31)), day) shouldBe false
    }

    @Test
    fun `a child's choices are a parent's or guardian's, by name, confirmed on their own number`() {
        Guardian.choosing(child = true, name = "  Test Parent ", relationship = "parent") shouldBe Guardian("Test Parent", "parent")
        Guardian.choosing(child = true, name = "Test Guardian", relationship = "guardian") shouldBe Guardian("Test Guardian", "guardian")
        listOf("self", "spouse", "child", "sibling", "relative", "other").forEach { whose ->
            shouldThrow<GuardianNumberNeeded> { Guardian.choosing(child = true, name = "Test Parent", relationship = whose) }
        }
        problems(child = true, name = " ", relationship = "parent") shouldContainExactly listOf("Required")
        problems(child = true, name = "a".repeat(101), relationship = "parent") shouldContainExactly listOf("Size")
    }

    @Test
    fun `an adult chooses for themselves on any number, and only a guardian's number names a guardian`() {
        Guardian.choosing(child = false, name = null, relationship = "relative") shouldBe null
        Guardian.choosing(child = false, name = "", relationship = "guardian") shouldBe null
        Guardian.choosing(child = false, name = "Test Guardian", relationship = "guardian") shouldBe Guardian("Test Guardian", "guardian")
        problems(child = false, name = "Test Parent", relationship = "parent") shouldContainExactly listOf("NotAllowed")
        Guardian("Test Guardian", "guardian").toString() shouldNotContain "Test"
    }

    private fun problems(
        child: Boolean,
        name: String,
        relationship: String,
    ): List<String> =
        shouldThrow<InvalidCapture> { Guardian.choosing(child, name, relationship) }
            .fieldErrors
            .also { errors -> errors.map { it.field } shouldContainExactly listOf("guardianName") }
            .map { it.code }
}
