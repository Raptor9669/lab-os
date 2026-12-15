package com.labos.connect.internal.domain

import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldMatch
import org.junit.jupiter.api.Test

@Verifies("REQ-CONN-001")
internal class EnrolmentCodeTest {
    @Test
    fun `a code is 12 characters of Crockford's base32, shown in three groups of four`() {
        val codes = List(SAMPLE) { EnrolmentCode.issue() }
        codes.forEach { it.display shouldMatch Regex("^[0-9A-HJKMNP-TV-Z]{4}(-[0-9A-HJKMNP-TV-Z]{4}){2}$") }
        codes.toSet().size shouldBe SAMPLE
    }

    @Test
    fun `a typed code is read the way Crockford reads it`() {
        val code = EnrolmentCode.parse("7KQM-3XPD-W9TA")
        code shouldNotBe null
        EnrolmentCode.parse("7kqm 3xpd w9ta") shouldBe code
        EnrolmentCode.parse(" 7KQM3XPDW9TA ") shouldBe code
        EnrolmentCode.parse("L0i0-o000-0000") shouldBe EnrolmentCode.parse("1010-0000-0000")
        EnrolmentCode.parse("7KQM-3XPD-W9TA")?.hash shouldBe code?.hash
    }

    @Test
    fun `anything else is no code`() {
        listOf("", "7KQM-3XPD-W9T", "7KQM-3XPD-W9TAA", "7KQM-3XPD-W9TU", "7KQM-3XPD-W9T!").forEach { EnrolmentCode.parse(it) shouldBe null }
    }

    @Test
    fun `only the hash is kept, and the code never shows in a log`() {
        val code = EnrolmentCode.issue()
        code.hash shouldMatch Regex("^[0-9a-f]{64}$")
        code.toString() shouldBe "EnrolmentCode(****)"
    }

    private companion object {
        const val SAMPLE = 200
    }
}
