package com.labos.reporting.internal.app

import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** What a signed version's verification page says of it (guide §10.6). */
internal class VerifiedStatusTest {
    @Test
    @Verifies("REQ-REPT-009", "REQ-REPT-017")
    fun `a version is superseded, being corrected, an interim, an amendment or valid, in that order`() {
        fun status(
            superseded: Boolean = false,
            beingAmended: Boolean = false,
            interim: Boolean = false,
            amendment: Boolean = false,
            voided: Boolean = false,
        ) = VerifiedStatus.of(superseded, beingAmended, interim, amendment, voided)

        status() shouldBe VerifiedStatus.VALID
        status(amendment = true) shouldBe VerifiedStatus.AMENDED
        status(interim = true) shouldBe VerifiedStatus.INTERIM
        // An amended interim still has tests to come, and its page says so.
        status(interim = true, amendment = true) shouldBe VerifiedStatus.INTERIM
        status(beingAmended = true, interim = true) shouldBe VerifiedStatus.BEING_AMENDED
        status(superseded = true, beingAmended = true, interim = true, amendment = true) shouldBe VerifiedStatus.SUPERSEDED
        // Whatever else is true of it, a voided version stands for nothing.
        status(voided = true, superseded = true, interim = true) shouldBe VerifiedStatus.VOIDED
        VerifiedStatus.entries.filter { it.caution } shouldBe
            listOf(VerifiedStatus.BEING_AMENDED, VerifiedStatus.SUPERSEDED, VerifiedStatus.VOIDED)
    }
}
