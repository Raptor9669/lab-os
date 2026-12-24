package com.labos.reporting.internal.domain

import com.labos.platform.UserId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.domain.OutdatedReason.EARLIER_RESULTS
import com.labos.reporting.internal.domain.OutdatedReason.PATIENT_DETAILS
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

@Verifies("REQ-REPT-033")
internal class OutdatedVersionTest {
    private val found = OutdatedVersion(ReportVersionId(UUID.randomUUID()), setOf(PATIENT_DETAILS), FOUND, version = 1)

    @Test
    fun `a later change adds its own reason, and puts right only what it checked`() {
        val both = found.rechecked(setOf(EARLIER_RESULTS), setOf(EARLIER_RESULTS), LATER)
        both shouldBe found.copy(reasons = setOf(PATIENT_DETAILS, EARLIER_RESULTS), foundAt = LATER, version = 2)

        both.rechecked(setOf(EARLIER_RESULTS), emptySet(), LATER.plusSeconds(1)) shouldBe
            both.copy(reasons = setOf(PATIENT_DETAILS), version = 3)
        found.rechecked(setOf(PATIENT_DETAILS), setOf(PATIENT_DETAILS), LATER) shouldBe found
    }

    @Test
    fun `a version kept as signed is listed again only by a later change that leaves it wrong`() {
        val kept = found.keptAsSigned(OutdatedVersion.Kept("Spelling only", LATER, UserId(UUID.randomUUID())))

        kept.version shouldBe 2
        kept.rechecked(setOf(PATIENT_DETAILS), setOf(PATIENT_DETAILS), FOUND) shouldBe kept
        kept.rechecked(setOf(PATIENT_DETAILS), emptySet(), LATER.plusSeconds(1)) shouldBe kept
        val again = LATER.plusSeconds(1)
        kept.rechecked(setOf(EARLIER_RESULTS), setOf(EARLIER_RESULTS), again) shouldBe
            OutdatedVersion(found.versionId, setOf(EARLIER_RESULTS), again, version = 3)
    }

    private companion object {
        val FOUND: Instant = Instant.parse("2026-12-14T05:00:00Z")
        val LATER: Instant = FOUND.plusSeconds(3600)
    }
}
