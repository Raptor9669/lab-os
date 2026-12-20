package com.labos.reporting.internal.app

import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import com.labos.reporting.ReportId
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.CoSigningRepository
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.domain.CoSigning
import com.labos.reporting.internal.domain.CoSigningStatus
import com.labos.reporting.internal.domain.InvalidCoSigningCancellation
import com.labos.reporting.internal.domain.NoCoSigning
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * Ends a co-signing before its last signature (ADR-106, REQ-REPT-032): what was signed is discarded,
 * its PDF cleared, and the report is signed afresh. A signatory at the report's site cancels one,
 * saying why, as when a colleague named in it is away; one whose report has moved on is discarded
 * as the report moves.
 */
@Service
internal class CoSignings(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val reports: ReportRepository,
    private val coSignings: CoSigningRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Cancels [reportId]'s open co-signing for [reason]. */
    @Transactional
    fun cancel(
        reportId: ReportId,
        reason: String,
    ) {
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.AUTHORISE, Purpose.CARE)
        val written = reason.trim()
        if (written.isEmpty() || written.length > CoSigning.MAX_REASON) {
            throw InvalidCoSigningCancellation(listOf(FieldError("reason", if (written.isEmpty()) "Required" else "Size")))
        }
        val report =
            reports.lock(reportId)?.takeIf { policy.allows(ReportingPermissions.AUTHORISE, it.siteId) } ?: throw ResourceNotFound("report")
        val open = coSignings.lockOpenOf(report.id) ?: throw NoCoSigning()
        close(open, written, clock.nowMicros())
        // The report's row version moves, so a batch made to co-sign it stops.
        reports.touch(report.id, report.version)
    }

    /** Discards [reportId]'s open co-signing, if it has one, at [at]: the report has moved on from what was signed. */
    fun discard(
        reportId: ReportId,
        at: Instant,
    ) {
        coSignings.lockOpenOf(reportId)?.let { close(it, CHANGED, at) }
    }

    private fun close(
        open: CoSigning,
        reason: String,
        at: Instant,
    ) {
        coSignings.close(open.id, CoSigningStatus.CANCELLED, at, reason)
        // The reason a signatory wrote stays on the co-signing; the trail says only whether the report changed.
        auditLog.record(
            AuditEntry(
                "reporting.co-signing.cancelled",
                ENTITY,
                open.id,
                Purpose.CARE,
                mapOf("report" to open.reportId.value, "changed" to (reason == CHANGED), "signed" to open.signatures.count { it.signed }),
            ),
        )
    }

    companion object {
        const val ENTITY = "reporting.co-signing"

        /** Why a co-signing ends when its report moves on from what was signed. */
        const val CHANGED = "changed"
    }
}
