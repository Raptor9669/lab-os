package com.labos.identity.internal.domain

import com.labos.identity.PatientId
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How likely duplicates are found and scored (implementation guide §22.7). The values are
 * versioned configuration (plan §6.1 principle 10): change them only with a new [version], so a
 * past warning can be explained by the rules that made it.
 *
 * Candidates are the patients in any of three blocks: those who share a mobile number with the
 * registration, and those of the same sex born within [estimatedBirthYearTolerance] years who
 * have the same pincode or a word of the name in common. The database returns at most
 * [maxCandidates] of them, most alike in name first.
 *
 * The score is the weighted sum of four agreements, each between 0 and 1:
 * - the names' trigram similarity, comparing [NameNormaliser] keys
 * - the birth dates: 1 for the same exact date, [sameYearBirthAgreement] for the same year, and
 *   less for each year apart, down to 0 beyond the tolerance. The tolerance is wider when either
 *   date is not exact.
 * - whether they share a mobile number. A family often shares one, so this alone never decides.
 * - whether they have the same pincode
 *
 * A score from [possibleThreshold] is a possible match, and from [likelyThreshold] a likely one.
 */
data class MatchingRules(
    val version: String,
    val nameWeight: Double,
    val birthWeight: Double,
    val mobileWeight: Double,
    val pincodeWeight: Double,
    val sameYearBirthAgreement: Double,
    val birthYearTolerance: Int,
    val estimatedBirthYearTolerance: Int,
    val possibleThreshold: Double,
    val likelyThreshold: Double,
    /** The trigram similarity from which the names count as similar, a reason shown to the desk. */
    val nameSimilarityThreshold: Double,
    /** The most candidates the database returns for scoring. */
    val maxCandidates: Int,
    /** The most matches shown to the desk. */
    val maxMatches: Int,
) {
    init {
        require(version.isNotBlank()) { "The matching rules need a version" }
        require(abs(nameWeight + birthWeight + mobileWeight + pincodeWeight - 1.0) < WEIGHT_TOLERANCE) { "The weights add up to 1" }
        require(listOf(nameWeight, birthWeight, mobileWeight, pincodeWeight).all { it >= 0.0 }) { "Weights are not negative" }
        require(sameYearBirthAgreement in 0.0..1.0) { "The same-year agreement is between 0 and 1" }
        require(birthYearTolerance in 0..estimatedBirthYearTolerance) { "The estimated tolerance is at least the exact one" }
        require(possibleThreshold > 0.0 && possibleThreshold <= likelyThreshold && likelyThreshold <= 1.0) {
            "0 < possible threshold <= likely threshold <= 1"
        }
        require(nameSimilarityThreshold in 0.0..1.0) { "The name similarity threshold is between 0 and 1" }
        require(maxCandidates >= maxMatches && maxMatches > 0) { "There are at least as many candidates as matches" }
    }

    /** Birth years far enough from [birthDate]'s to rule a patient out before scoring. */
    fun birthYearWindow(birthDate: BirthDate): IntRange =
        (birthDate.date.year - estimatedBirthYearTolerance)..(birthDate.date.year + estimatedBirthYearTolerance)

    private companion object {
        const val WEIGHT_TOLERANCE = 1e-9
    }
}

/** A patient the database found for a registration, with the name similarity it computed. */
data class MatchCandidate(
    val patientId: PatientId,
    val nameSimilarity: Double,
    val birthDate: BirthDate,
    val pincode: Pincode?,
    val sharesMobile: Boolean,
)

enum class MatchStrength(
    val code: String,
) {
    LIKELY("likely"),
    POSSIBLE("possible"),
}

/** Why a patient was offered as a match, shown to the desk. */
enum class MatchReason(
    val code: String,
) {
    SIMILAR_NAME("similar_name"),
    SAME_BIRTH_DATE("same_birth_date"),
    CLOSE_BIRTH_YEAR("close_birth_year"),
    SHARED_MOBILE("shared_mobile"),
    SAME_PINCODE("same_pincode"),
}

/** A candidate scored against a registration. */
data class MatchScore(
    val patientId: PatientId,
    val score: Double,
    val strength: MatchStrength,
    val reasons: Set<MatchReason>,
)

/** Scores candidates against a registration with the [rules]. Nothing is ever merged automatically. */
class MatchScorer(
    private val rules: MatchingRules,
) {
    /** The candidates that are at least possible matches, most likely first. */
    fun matches(
        registration: PatientDetails,
        candidates: List<MatchCandidate>,
    ): List<MatchScore> =
        candidates
            .mapNotNull { score(registration, it) }
            .sortedWith(compareByDescending<MatchScore> { it.score }.thenBy { it.patientId.value })
            .take(rules.maxMatches)

    /** [candidate]'s score, or null when it is below the possible threshold. */
    fun score(
        registration: PatientDetails,
        candidate: MatchCandidate,
    ): MatchScore? {
        val reasons = mutableSetOf<MatchReason>()
        val name = candidate.nameSimilarity.coerceIn(0.0, 1.0)
        if (name >= rules.nameSimilarityThreshold) reasons += MatchReason.SIMILAR_NAME
        val birth = birthAgreement(registration.birthDate, candidate.birthDate)?.also { reasons += it.second }?.first ?: 0.0
        val mobile = if (candidate.sharesMobile) 1.0 else 0.0
        if (candidate.sharesMobile) reasons += MatchReason.SHARED_MOBILE
        val pincode = registration.address?.pincode
        val samePincode = pincode != null && pincode == candidate.pincode
        if (samePincode) reasons += MatchReason.SAME_PINCODE

        val score =
            rules.nameWeight * name + rules.birthWeight * birth + rules.mobileWeight * mobile +
                rules.pincodeWeight * (if (samePincode) 1.0 else 0.0)
        val rounded = (score * PERCENT).roundToInt() / PERCENT
        val strength =
            when {
                rounded >= rules.likelyThreshold -> MatchStrength.LIKELY
                rounded >= rules.possibleThreshold -> MatchStrength.POSSIBLE
                else -> return null
            }
        return MatchScore(candidate.patientId, rounded, strength, reasons)
    }

    /** How well two birth dates agree, and why; null when they are too far apart to count. */
    private fun birthAgreement(
        registered: BirthDate,
        candidate: BirthDate,
    ): Pair<Double, MatchReason>? {
        val bothExact = registered.precision == BirthDatePrecision.EXACT && candidate.precision == BirthDatePrecision.EXACT
        if (bothExact && registered.date == candidate.date) return 1.0 to MatchReason.SAME_BIRTH_DATE
        val tolerance = if (bothExact) rules.birthYearTolerance else rules.estimatedBirthYearTolerance
        val yearsApart = abs(registered.date.year - candidate.date.year)
        if (yearsApart > tolerance) return null
        return rules.sameYearBirthAgreement * (1.0 - yearsApart.toDouble() / (tolerance + 1)) to MatchReason.CLOSE_BIRTH_YEAR
    }

    private companion object {
        const val PERCENT = 100.0
    }
}
