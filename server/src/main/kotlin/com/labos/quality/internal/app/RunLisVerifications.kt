package com.labos.quality.internal.app

import com.labos.instruments.InstrumentResult
import com.labos.instruments.InstrumentResultId
import com.labos.instruments.InstrumentResults
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.StaleVersion
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.platform.todayInIst
import com.labos.quality.PrintedTest
import com.labos.quality.PrintedTestQuery
import com.labos.quality.PrintedValues
import com.labos.quality.VerifiableResults
import com.labos.quality.VerifiableTestResult
import com.labos.quality.internal.QualityFeatures
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.db.LisVerificationRepository
import com.labos.quality.internal.domain.AnalyzerReading
import com.labos.quality.internal.domain.InvalidVerification
import com.labos.quality.internal.domain.LisVerification
import com.labos.quality.internal.domain.PrintedReading
import com.labos.quality.internal.domain.StoredReading
import com.labos.quality.internal.domain.ValueOutcome
import com.labos.quality.internal.domain.VerificationOutcome
import com.labos.quality.internal.domain.VerificationReviewed
import com.labos.quality.internal.domain.VerificationRules
import com.labos.quality.internal.domain.VerifiedValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * LIS verification (REQ-QUAL-009, REQ-QUAL-010, ADR-085), run and reviewed by the quality manager
 * and the lab admin for the sites they work at: the analyzer's value of each test result picked,
 * side by side with the value stored and the value printed, kept as it was found.
 */
@Service
internal class RunLisVerifications(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val results: VerifiableResults,
    private val instruments: InstrumentResults,
    private val printed: PrintedValues,
    private val verifications: LisVerificationRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Verifies [siteId] over [from] to [until], both days included, in India. */
    @Transactional
    fun start(
        siteId: SiteId,
        from: LocalDate,
        until: LocalDate,
    ): LisVerification {
        entitlements.require(QualityFeatures.LIS_VERIFICATION)
        policy.require(QualityPermissions.RUN_VERIFICATIONS, Purpose.QUALITY, siteId)
        sites.find(siteId) ?: throw ResourceNotFound("site")
        checkPeriod(from, until)
        val picked =
            results
                .pick(siteId, from.atStartOfDay(IST).toInstant(), until.plusDays(1).atStartOfDay(IST).toInstant())
                .sortedWith(compareBy({ it.testCode }, { it.validatedAt }))
        val values = compare(picked)
        val verification =
            LisVerification(
                id = Ids.new(),
                siteId = siteId,
                from = from,
                until = until,
                outcome = VerificationRules.outcome(values),
                testTypes = VerificationRules.testTypes(values),
                compared = values.count { it.outcome != ValueOutcome.NOT_PRINTED },
                mismatched = values.count { it.outcome == ValueOutcome.MISMATCH },
                notPrinted = values.count { it.outcome == ValueOutcome.NOT_PRINTED },
                createdAt = clock.nowMicros(),
                createdBy = actor(),
                review = null,
                version = 1,
            )
        verifications.insert(verification, values)
        audit(
            "quality.lis-verification.run",
            verification.id,
            mapOf(
                "site" to siteId.value,
                "outcome" to verification.outcome,
                "testTypes" to verification.testTypes,
                "mismatched" to verification.mismatched,
            ),
        )
        return verification
    }

    /** Reviews verification [id], seen at [version], with [note]: what was found and done, which a failed one must have. */
    @Transactional
    fun review(
        id: UUID,
        version: Int,
        note: String?,
    ): LisVerification {
        val verification = reviewable(id, version)
        val kept = checkNote(note, verification.outcome)
        verifications.review(verification, LisVerification.Review(clock.nowMicros(), actor(), kept))
        audit("quality.lis-verification.reviewed", id, mapOf("site" to verification.siteId.value, "outcome" to verification.outcome))
        return checkNotNull(verifications.find(id)) { "A verification just reviewed is there" }
    }

    /** Verification [id], locked, if the staff member runs verifications at its site, saw [version] and it isn't reviewed. */
    private fun reviewable(
        id: UUID,
        version: Int,
    ): LisVerification {
        entitlements.require(QualityFeatures.LIS_VERIFICATION)
        policy.require(QualityPermissions.RUN_VERIFICATIONS, Purpose.QUALITY)
        val verification =
            verifications.lock(id)?.takeIf { policy.allows(QualityPermissions.RUN_VERIFICATIONS, it.siteId) }
                ?: throw ResourceNotFound("lis-verification")
        if (verification.version != version) throw StaleVersion()
        if (verification.review != null) throw VerificationReviewed()
        return verification
    }

    /** [note] as kept, or null for none: a failed verification must have one, of at most 2,000 characters. */
    private fun checkNote(
        note: String?,
        outcome: VerificationOutcome,
    ): String? {
        val kept = note?.trim()?.takeIf(String::isNotEmpty)
        val error =
            when {
                kept == null -> FieldError("note", "Required").takeIf { outcome == VerificationOutcome.FAILED }
                kept.length > VerificationRules.MAX_NOTE -> FieldError("note", "Size")
                kept.any { it.isISOControl() && it != '\n' } -> FieldError("note", "Size")
                else -> null
            }
        if (error != null) throw InvalidVerification(listOf(error))
        return kept
    }

    /** Each picked value, with the analyzer's and the printed one beside it. */
    private fun compare(picked: List<VerifiableTestResult>): List<VerifiedValue> {
        val received = instruments.find(picked.flatMap { test -> test.values.map { it.instrumentResultId } }.toSet())
        val queries = picked.associateWith { PrintedTestQuery(it.visitId, it.sampleId, it.testName) }
        val prints = printed.printed(queries.values.toSet())
        return picked.flatMap { test ->
            val print = prints[queries.getValue(test)]
            test.values.map { value ->
                VerifiedValue(
                    testResultId = test.id,
                    testId = test.testId,
                    testCode = test.testCode,
                    testName = test.testName,
                    sampleId = test.sampleId,
                    validatedAt = test.validatedAt,
                    parameterCode = value.parameterCode,
                    parameterName = value.parameterName,
                    analyzerId = value.analyzerId,
                    analyzer = reading(received, value.instrumentResultId),
                    stored = StoredReading(value.value, value.reportedValue, value.unit),
                    printed = print?.let { reading(it, value.parameterName) },
                )
            }
        }
    }

    private fun reading(
        received: Map<InstrumentResultId, InstrumentResult>,
        id: InstrumentResultId,
    ): AnalyzerReading? = received[id]?.let { AnalyzerReading(it.value, it.units, it.receivedAt) }

    private fun reading(
        print: PrintedTest,
        parameter: String,
    ): PrintedReading {
        val value = print.values[parameter]
        return PrintedReading(print.reportVersion, print.signedAt, value?.value, value?.unit)
    }

    private fun checkPeriod(
        from: LocalDate,
        until: LocalDate,
    ) {
        val errors =
            buildList {
                when {
                    until < from -> add(FieldError("until", "Order"))
                    ChronoUnit.DAYS.between(from, until) >= VerificationRules.MAX_DAYS -> add(FieldError("from", "Size"))
                }
                if (until > clock.todayInIst()) add(FieldError("until", "Future"))
            }
        if (errors.isNotEmpty()) throw InvalidVerification(errors)
    }

    private fun audit(
        action: String,
        id: UUID,
        detail: Map<String, Any?>,
    ) {
        auditLog.record(AuditEntry(action, LIS_VERIFICATION, id, Purpose.QUALITY, detail))
    }

    private fun actor(): UserId = checkNotNull(ActorContext.current().userId) { "Staff run LIS verifications" }

    companion object {
        const val LIS_VERIFICATION = "quality.lis-verification"
    }
}
