package com.labos.catalog.internal.domain

import com.labos.platform.IllegalTransition
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

@Verifies("REQ-CATL-003")
class TestMappingTest {
    private val admin = UUID.randomUUID()
    private val pathologist = UUID.randomUUID()
    private val at = Instant.parse("2026-12-14T05:30:00Z")
    private val unmapped = TestMapping.imported(UUID.randomUUID(), "HB01", "Haemoglobin", suggestion = null, at)

    @Test
    fun `a new test is unmapped, or proposed when a base test is suggested`() {
        unmapped.status shouldBe MappingStatus.UNMAPPED
        val suggested = TestMapping.imported(UUID.randomUUID(), "HB01", "Haemoglobin", suggestion = "HB", at)
        suggested.status shouldBe MappingStatus.PROPOSED
        suggested.baseTestCode shouldBe "HB"
        suggested.suggested shouldBe true
        suggested.proposedBy shouldBe null
    }

    @Test
    fun `only a proposal is approved or rejected, and a rejection needs a reason`() {
        shouldThrow<IllegalTransition> { unmapped.approve(pathologist, at, null) }.code shouldBe TestMapping.NOT_PROPOSED

        val proposed = unmapped.propose("HB", admin, at)
        val approved = proposed.approve(pathologist, at, " ")
        approved.status shouldBe MappingStatus.APPROVED
        approved.reviewedBy shouldBe pathologist
        approved.reviewNote shouldBe null
        shouldThrow<IllegalTransition> { approved.reject(pathologist, at, "Wrong specimen") }

        shouldThrow<RejectionNeedsReason> { proposed.reject(pathologist, at, "  ") }
        proposed.reject(pathologist, at, "Wrong specimen").reviewNote shouldBe "Wrong specimen"
    }

    @Test
    fun `any change after a review sends the mapping back for review`() {
        val approved = unmapped.propose("HB", admin, at).approve(pathologist, at, null)

        val reproposed = approved.propose(null, admin, at)
        reproposed.status shouldBe MappingStatus.PROPOSED
        reproposed.baseTestCode shouldBe null
        reproposed.reviewedBy shouldBe null

        val renamed = approved.renamed("Haemoglobin (Hb)", suggestion = null, at)
        renamed.status shouldBe MappingStatus.PROPOSED
        renamed.baseTestCode shouldBe "HB"
        renamed.labName shouldBe "Haemoglobin (Hb)"
        approved.renamed("Haemoglobin", suggestion = "TLC", at) shouldBe approved
    }

    @Test
    fun `a renamed test with nothing proposed takes the new suggestion, or none`() {
        val rejected = unmapped.propose("TLC", admin, at).reject(pathologist, at, "Not a count")

        rejected.renamed("Hb", suggestion = "HB", at).let {
            it.status shouldBe MappingStatus.PROPOSED
            it.baseTestCode shouldBe "HB"
            it.suggested shouldBe true
        }
        rejected.renamed("Hb", suggestion = null, at).let {
            it.status shouldBe MappingStatus.UNMAPPED
            it.baseTestCode shouldBe null
            it.reviewNote shouldBe null
        }
    }
}
