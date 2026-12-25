package com.labos.reporting.internal.domain

import com.labos.platform.CouncilRegistration
import com.labos.platform.Degree
import com.labos.platform.Department
import com.labos.platform.Qualification
import com.labos.platform.StaffProfile
import com.labos.platform.Subject
import com.labos.platform.UserId
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The signatory engine (plan §11, ADR-047), on an invented report and invented signatories, with
 * the fixture's signatory rules rather than a rule-pack's.
 */
@Verifies("REQ-REPT-006")
class SignatoryEngineTest {
    private val content = ReportContentFixture.content()

    @Test
    fun `a pathologist with a current council registration may sign a ready haematology report`() {
        val eligibility = SignatoryEngine.check(content, pathologist(), TODAY)

        eligibility.eligible shouldBe true
        eligibility.blocks.shouldBeEmpty()
    }

    @Test
    fun `someone the registry knows nothing of is blocked for want of a registration and a qualification`() {
        reasons(SignatoryEngine.check(content, null, TODAY)) shouldContainExactly
            listOf(SigningBlockReason.NO_COUNCIL_REGISTRATION, SigningBlockReason.NO_QUALIFICATION)
        reasons(SignatoryEngine.check(content, pathologist().copy(qualifications = emptySet()), TODAY)) shouldContainExactly
            listOf(SigningBlockReason.NO_QUALIFICATION)
    }

    @Test
    fun `a council registration is valid to the end of its last day, in India`() {
        val lapsing = pathologist(validUntil = TODAY)
        val lapsed = pathologist(validUntil = TODAY.minusDays(1))

        SignatoryEngine.check(content, lapsing, TODAY).eligible shouldBe true
        reasons(SignatoryEngine.check(content, lapsed, TODAY)) shouldContainExactly listOf(SigningBlockReason.COUNCIL_REGISTRATION_EXPIRED)
        SignatoryEngine.check(content, pathologist(validUntil = null), TODAY).eligible shouldBe true
    }

    @Test
    fun `a signatory signs only within the subjects of their qualifications`() {
        val biochemist = pathologist().copy(qualifications = setOf(Qualification(Degree.DNB, Subject.BIOCHEMISTRY)))
        val both = biochemist.copy(qualifications = biochemist.qualifications + Qualification(Degree.MD, Subject.PATHOLOGY))

        SignatoryEngine.check(content, biochemist, TODAY).blocks shouldContainExactly
            listOf(SigningBlock(SigningBlockReason.OUTSIDE_SUBJECT, "CBC", Department.HAEMATOLOGY))
        SignatoryEngine.check(content, both, TODAY).eligible shouldBe true
    }

    @Test
    fun `a test whose version names no department can't be signed by anyone`() {
        val test = content.tests.single()
        val unplaced = content.copy(tests = listOf(test.copy(version = test.version.copy(department = null))))

        SignatoryEngine.check(unplaced, pathologist(), TODAY).blocks shouldContainExactly
            listOf(SigningBlock(SigningBlockReason.DEPARTMENT_NOT_SET, "CBC"))
    }

    @Test
    fun `a draft, or a site that lacks a detail its reports print, can't be signed yet`() {
        val draft = content.copy(report = content.report.copy(status = ReportStatus.DRAFT))
        val noAddress = draft.copy(site = draft.site.copy(address = null))

        reasons(SignatoryEngine.check(noAddress, pathologist(), TODAY)) shouldContainExactly
            listOf(SigningBlockReason.REPORT_NOT_READY, SigningBlockReason.SITE_DETAILS_MISSING)
    }

    @Test
    @Verifies("REQ-REPT-017")
    fun `an interim is a draft with a validated test, also one being amended, but not a ready report or a draft with none`() {
        val draft = content.copy(report = content.report.copy(status = ReportStatus.DRAFT, progress = ReportProgress(2, 1, 0)))
        val empty = draft.copy(report = draft.report.copy(progress = ReportProgress(2, 0, 0)))
        val amending =
            draft.copy(report = draft.report.copy(amendment = Amendment(1, "Corrected", Instant.EPOCH, UserId(UUID.randomUUID()))))

        listOf(draft, amending).forEach { SignatoryEngine.check(it, pathologist(), TODAY, interim = true).eligible shouldBe true }
        listOf(content, empty).forEach {
            reasons(SignatoryEngine.check(it, pathologist(), TODAY, interim = true)) shouldContainExactly
                listOf(SigningBlockReason.REPORT_NOT_READY)
        }
    }

    @Test
    fun `a test validated against details or a range since corrected, or after the comment was written, holds the report for everyone`() {
        val test = content.tests.single()
        val result = checkNotNull(test.result)
        val corrected = content.copy(tests = listOf(test.copy(result = result.copy(patientCorrected = true, rangesCorrected = true))))
        val commented =
            content.copy(
                report = content.report.copy(comment = SignatoryComment("Fixture comment", Instant.EPOCH, UserId(UUID.randomUUID()))),
            )

        SignatoryEngine.check(corrected, pathologist(), TODAY).blocks shouldContainExactly
            listOf(SigningBlock(SigningBlockReason.PATIENT_CORRECTED, "CBC"), SigningBlock(SigningBlockReason.RANGES_CORRECTED, "CBC"))
        reasons(SignatoryEngine.check(commented, pathologist(), TODAY)) shouldContainExactly listOf(SigningBlockReason.COMMENT_OUTDATED)
        SignatoryEngine.outdated(content).shouldBeEmpty()
        // No colleague's signature lifts it.
        val mixed =
            mixed().let {
                it.copy(report = it.report.copy(comment = SignatoryComment("Fixture comment", Instant.EPOCH, UserId(UUID.randomUUID()))))
            }
        SignatoryEngine.check(mixed, pathologist(), TODAY).coSignatureFor shouldBe emptySet()
    }

    @Test
    fun `under a rule-pack that doesn't say who signs which reports, no one may sign`() {
        val silent = content.copy(rules = content.rules.copy(signatories = null))

        reasons(SignatoryEngine.check(silent, pathologist(), TODAY)) shouldContainExactly listOf(SigningBlockReason.NO_SIGNATORY_RULES)
    }

    @Test
    @Verifies("REQ-REPT-032")
    fun `a report with a test outside the signatory's subjects is signed with colleagues who cover the rest`() {
        val mixed = mixed()
        val biochemist = biochemist()
        val alone = SignatoryEngine.check(mixed, pathologist(), TODAY)

        alone.eligible shouldBe false
        alone.coSignatureFor shouldBe setOf(Department.BIOCHEMISTRY)
        SignatoryEngine.plan(mixed, pathologist(), emptyList(), TODAY) shouldBe null
        val lead = pathologist()
        val plan = checkNotNull(SignatoryEngine.plan(mixed, lead, listOf(pathologist(), lead, biochemist, biochemist()), TODAY))
        plan.leadDepartments shouldBe setOf(Department.HAEMATOLOGY)
        // Only the colleague needed signs, once: a second pathologist, the signatory themselves and a second biochemist don't.
        plan.coSignatories shouldContainExactly listOf(biochemist to setOf(Department.BIOCHEMISTRY))
        plan.shares.map { it.departments } shouldContainExactly listOf(setOf(Department.HAEMATOLOGY), setOf(Department.BIOCHEMISTRY))

        // Started by the biochemist, the pathologist co-signs the blood count.
        val reversed = checkNotNull(SignatoryEngine.plan(mixed, biochemist, listOf(lead), TODAY))
        reversed.coSignatories shouldContainExactly listOf(lead to setOf(Department.HAEMATOLOGY))
        // A report within the signatory's subjects needs no one else, whoever is named.
        checkNotNull(SignatoryEngine.plan(content, lead, listOf(biochemist), TODAY)).coSigned shouldBe false
    }

    @Test
    @Verifies("REQ-REPT-032")
    fun `no one co-signs without a valid registration, outside their subjects, or for a signatory who covers nothing or is blocked`() {
        val mixed = mixed()
        val lapsed = biochemist(validUntil = TODAY.minusDays(1))
        val microbiologist = biochemist().copy(qualifications = setOf(Qualification(Degree.MD, Subject.MICROBIOLOGY)))

        SignatoryEngine.plan(mixed, pathologist(), listOf(lapsed), TODAY) shouldBe null
        SignatoryEngine.plan(mixed, pathologist(), listOf(microbiologist), TODAY) shouldBe null
        // A signatory none of whose subjects the report touches doesn't start it for others.
        SignatoryEngine.check(mixed, microbiologist, TODAY).coSignatureFor shouldBe emptySet()
        SignatoryEngine.plan(mixed, microbiologist, listOf(pathologist(), biochemist()), TODAY) shouldBe null
        // Another block, such as a lapsed registration, isn't a co-signatory's to lift.
        val expired = SignatoryEngine.check(mixed, pathologist(validUntil = TODAY.minusDays(1)), TODAY)
        expired.coSignatureFor shouldBe emptySet()
        SignatoryEngine.plan(mixed, pathologist(validUntil = TODAY.minusDays(1)), listOf(biochemist()), TODAY) shouldBe null

        val biochemistry = setOf(Department.BIOCHEMISTRY)
        SignatoryEngine.mayCoSign(mixed, biochemist(), biochemistry, TODAY) shouldBe true
        SignatoryEngine.mayCoSign(mixed, lapsed, biochemistry, TODAY) shouldBe false
        SignatoryEngine.mayCoSign(mixed, pathologist(), biochemistry, TODAY) shouldBe false
        SignatoryEngine.mayCoSign(mixed, null, biochemistry, TODAY) shouldBe false
        SignatoryEngine.mayCoSign(mixed.copy(site = mixed.site.copy(address = null)), biochemist(), biochemistry, TODAY) shouldBe false
    }

    /** The fixture's report with a second test, in biochemistry. */
    private fun mixed(): ReportContent {
        val test = content.tests.single()
        val glucose = test.copy(item = test.item.copy(testCode = "GLU"), version = test.version.copy(department = Department.BIOCHEMISTRY))
        return content.copy(tests = listOf(test, glucose))
    }

    private fun biochemist(validUntil: LocalDate? = TODAY.plusYears(2)): StaffProfile =
        pathologist(validUntil).copy(qualifications = setOf(Qualification(Degree.MD, Subject.BIOCHEMISTRY)))

    private fun reasons(eligibility: SigningEligibility): List<SigningBlockReason> = eligibility.blocks.map { it.reason }

    private fun pathologist(validUntil: LocalDate? = TODAY.plusYears(2)): StaffProfile =
        StaffProfile(
            userId = UserId(UUID.randomUUID()),
            registeredName = "Dr Fixture Signatory",
            qualifications = setOf(Qualification(Degree.MD, Subject.PATHOLOGY)),
            councilRegistration = CouncilRegistration("Fixture Medical Council", "FMC/0001", validUntil),
        )

    private companion object {
        val TODAY: LocalDate = LocalDate.of(2026, 12, 16)
    }
}
