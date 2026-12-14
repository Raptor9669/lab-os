package com.labos.identity.internal.domain

import com.labos.identity.PatientId
import com.labos.identity.Sex
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

@Verifies("REQ-IDEN-005")
class MatchScorerTest {
    private val rules =
        MatchingRules(
            version = "test",
            nameWeight = 0.5,
            birthWeight = 0.25,
            mobileWeight = 0.15,
            pincodeWeight = 0.10,
            sameYearBirthAgreement = 0.8,
            birthYearTolerance = 1,
            estimatedBirthYearTolerance = 5,
            possibleThreshold = 0.6,
            likelyThreshold = 0.8,
            nameSimilarityThreshold = 0.45,
            maxCandidates = 200,
            maxMatches = 3,
        )
    private val scorer = MatchScorer(rules)
    private val today = LocalDate.of(2026, 12, 14)
    private val born = LocalDate.of(1985, 4, 20)

    private val registration =
        PatientForm(
            fullName = "Rahul Sharma",
            sex = Sex.MALE,
            birth = BirthInput.OnDate(born),
            contacts = listOf(PatientForm.ContactForm("9876543210", ContactRelationship.SELF)),
            pincode = "122001",
        ).toDetails(today)

    private fun candidate(
        nameSimilarity: Double = 1.0,
        birthDate: BirthDate = BirthDate(born, BirthDatePrecision.EXACT),
        pincode: String? = "122001",
        sharesMobile: Boolean = true,
    ) = MatchCandidate(PatientId.new(), nameSimilarity, birthDate, pincode?.let(Pincode::of), sharesMobile)

    @Test
    fun `the same person with the same details is a likely match, with every reason`() {
        val match = scorer.score(registration, candidate()).shouldNotBeNull()

        match.score shouldBe 1.0
        match.strength shouldBe MatchStrength.LIKELY
        match.reasons shouldBe
            setOf(MatchReason.SIMILAR_NAME, MatchReason.SAME_BIRTH_DATE, MatchReason.SHARED_MOBILE, MatchReason.SAME_PINCODE)
    }

    @Test
    fun `an age given last time instead of a date still matches, within the wider tolerance`() {
        val estimatedTwoYearsOff = BirthDate(LocalDate.of(1987, 12, 14), BirthDatePrecision.ESTIMATED)

        val match = scorer.score(registration, candidate(birthDate = estimatedTwoYearsOff)).shouldNotBeNull()

        match.strength shouldBe MatchStrength.LIKELY
        match.reasons shouldBe
            setOf(MatchReason.SIMILAR_NAME, MatchReason.CLOSE_BIRTH_YEAR, MatchReason.SHARED_MOBILE, MatchReason.SAME_PINCODE)
    }

    @Test
    fun `exact dates years apart are not the same birth`() {
        val match = scorer.score(registration, candidate(birthDate = BirthDate(LocalDate.of(1988, 4, 20), BirthDatePrecision.EXACT)))

        match.shouldNotBeNull().reasons.contains(MatchReason.CLOSE_BIRTH_YEAR) shouldBe false
    }

    @Test
    fun `a shared mobile number and pincode alone are never a match, as for a family`() {
        val relative = candidate(nameSimilarity = 0.3, birthDate = BirthDate(LocalDate.of(2016, 6, 1), BirthDatePrecision.EXACT))

        scorer.score(registration, relative).shouldBeNull()
    }

    @Test
    fun `a similar name and birth year without contact details is a possible match`() {
        val match = scorer.score(registration, candidate(nameSimilarity = 0.9, pincode = null, sharesMobile = false)).shouldNotBeNull()

        match.score shouldBe 0.70
        match.strength shouldBe MatchStrength.POSSIBLE
    }

    @Test
    fun `matches come most likely first, and at most as many as the rules allow`() {
        val candidates = listOf(0.7, 0.95, 0.8, 1.0, 0.85).map { candidate(nameSimilarity = it) }

        val matches = scorer.matches(registration, candidates)

        matches.map { it.score } shouldBe listOf(1.0, 0.98, 0.93)
    }

    @Test
    fun `rules that don't add up are refused at startup`() {
        shouldThrow<IllegalArgumentException> { rules.copy(nameWeight = 0.6) }
        shouldThrow<IllegalArgumentException> { rules.copy(possibleThreshold = 0.9) }
        shouldThrow<IllegalArgumentException> { rules.copy(version = " ") }
        shouldThrow<IllegalArgumentException> { rules.copy(maxCandidates = 2) }
    }
}
