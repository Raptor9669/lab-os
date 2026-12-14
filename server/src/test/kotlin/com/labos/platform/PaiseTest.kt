package com.labos.platform

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

internal class PaiseTest {
    @Test
    fun `amounts add up exactly, and an overflow fails rather than wraps`() {
        listOf(Paise(45_000), Paise(15_050), Paise.ZERO).total() shouldBe Paise(60_050)
        emptyList<Paise>().total() shouldBe Paise.ZERO
        shouldThrow<ArithmeticException> { Paise(Long.MAX_VALUE) + Paise(1) }
    }
}
