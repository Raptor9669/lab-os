package com.labos.platform

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

@Verifies("REQ-PLAT-008")
class ETagsTest {
    @Test
    fun `a record's version is its strong ETag`() {
        ETags.of(3) shouldBe "\"3\""
        ETags.expectedVersion("\"3\"") shouldBe 3
        ETags.expectedVersion(" \"12\" ") shouldBe 12
    }

    @Test
    fun `anything but a single strong ETag can never match, so it is stale`() {
        val notOneStrongETag = listOf("3", "W/${ETags.of(3)}", "${ETags.of(3)}, ${ETags.of(4)}", "*", "\"\"", "\"abc\"", "\"9999999999\"")

        notOneStrongETag.forEach { ifMatch ->
            shouldThrow<StaleVersion> { ETags.expectedVersion(ifMatch) }
        }
    }
}
