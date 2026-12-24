package com.labos.quality.internal.app

import com.labos.instruments.Analyzers
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.quality.QcSubject
import com.labos.quality.events.QcViolationResolved
import com.labos.quality.internal.QualityFeatures
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.db.QcRunRepository
import com.labos.quality.internal.domain.ActionRecorded
import com.labos.quality.internal.domain.CorrectiveAction
import com.labos.quality.internal.domain.InvalidResolution
import com.labos.quality.internal.domain.PassingRunMissing
import com.labos.quality.internal.domain.QcResolution
import com.labos.quality.internal.domain.QcRun
import com.labos.quality.internal.domain.QcViolation
import com.labos.quality.internal.domain.ViolationResolved
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * What a signatory or the quality manager does about a violation (ADR-083, ADR-126): records the
 * corrective action once (REQ-QUAL-015), and resolves it, which lets the test's results from the
 * analyzer through again, once a later run passed and ran what failed (REQ-QUAL-005) and the results
 * released since the last good run were reviewed (REQ-QUAL-016).
 */
@Service
internal class ResolveQcViolations(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val runs: QcRunRepository,
    private val atRisk: FindResultsAtRisk,
    private val analyzers: Analyzers,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** Records what was done about [id], seen at [version], and whether the rules start afresh from it. */
    @Transactional
    fun recordAction(
        id: UUID,
        version: Int,
        text: String,
        countsAfresh: Boolean,
    ): QcViolation {
        val violation = openViolation(id, version)
        if (violation.action != null) throw ActionRecorded()
        return record(violation, text, countsAfresh)
    }

    /**
     * Resolves [id], seen at [version], with what the review of the results at risk found.
     * [correctiveAction] is recorded too when it wasn't before, and starts nothing afresh.
     */
    @Transactional
    fun resolve(
        id: UUID,
        version: Int,
        correctiveAction: String?,
        resultsReview: String?,
    ): QcViolation {
        val open = openViolation(id, version)
        val violation =
            when {
                open.action == null -> record(open, correctiveAction.orEmpty(), countsAfresh = false)
                correctiveAction != null -> throw ActionRecorded()
                else -> open
            }
        val failed = checkNotNull(runs.find(violation.runId))
        val passing = passingRun(violation, failed)
        val doubted = atRisk.since(violation, failed, passing)
        val review = resultsReview?.let { textOf("resultsReview", it) }
        if (review == null && doubted.anyValidated) throw InvalidResolution(listOf(FieldError("resultsReview", "Required")))
        val now = clock.nowMicros()
        runs.resolve(violation, QcResolution(now, actor(), passing.id, review))
        audit("quality.qc-violation.resolved", id, mapOf("resolvingRun" to passing.id, "resultsAtRisk" to doubted.results.size))
        events.publishEvent(QcViolationResolved(Ids.new(), TenantContext.current(), now, id, violation.analyzerId, violation.testId))
        return checkNotNull(runs.findViolation(id))
    }

    private fun record(
        violation: QcViolation,
        text: String,
        countsAfresh: Boolean,
    ): QcViolation {
        runs.recordAction(violation, CorrectiveAction(textOf("correctiveAction", text), countsAfresh, clock.nowMicros(), actor()))
        audit("quality.qc-violation.action-recorded", violation.id, mapOf("countsAfresh" to countsAfresh))
        return checkNotNull(runs.findViolation(violation.id))
    }

    /** The first run found that shows [failed]'s fault fixed. */
    private fun passingRun(
        violation: QcViolation,
        failed: QcRun,
    ): QcRun {
        val passed = runs.passedAfter(QcSubject(violation.analyzerId, violation.testId), failed.runAt, LATER_RUNS)
        return passed.firstOrNull { it.answers(failed, passed) } ?: throw PassingRunMissing()
    }

    /** The violation [id], locked, if the staff member resolves violations at its analyzer's site, saw [version] and it is open. */
    private fun openViolation(
        id: UUID,
        version: Int,
    ): QcViolation {
        entitlements.require(QualityFeatures.QC)
        policy.require(QualityPermissions.RESOLVE, Purpose.QUALITY)
        val found = runs.findViolation(id) ?: throw ResourceNotFound("qc-violation")
        val analyzer = analyzers.find(listOf(found.analyzerId))[found.analyzerId]
        if (analyzer == null || !policy.allows(QualityPermissions.RESOLVE, analyzer.siteId)) throw ResourceNotFound("qc-violation")
        runs.lock(QcSubject(found.analyzerId, found.testId))
        val violation = checkNotNull(runs.lockViolation(id))
        if (!violation.open) throw ViolationResolved()
        if (violation.version != version) throw StaleVersion()
        return violation
    }

    /** [text] as kept: at least a character and at most [QcViolation.MAX_TEXT], with no control characters but line breaks and tabs. */
    private fun textOf(
        field: String,
        text: String,
    ): String {
        val kept = text.trim()
        val fits = kept.isNotEmpty() && kept.length <= QcViolation.MAX_TEXT
        if (!fits || kept.any { it.isISOControl() && it !in "\n\t" }) throw InvalidResolution(listOf(FieldError(field, "Size")))
        return kept
    }

    private fun audit(
        action: String,
        id: UUID,
        detail: Map<String, Any?>,
    ) {
        auditLog.record(AuditEntry(action, VIOLATION, id, Purpose.QUALITY, detail))
    }

    private fun actor(): UserId = checkNotNull(ActorContext.current().userId) { "Staff resolve QC violations" }

    companion object {
        const val VIOLATION = "quality.qc-violation"

        /** The passing runs after a rejected one that are looked through for one that ran what failed. */
        const val LATER_RUNS = 50
    }
}
