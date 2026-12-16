package com.labos.reporting.internal.app

import com.labos.platform.TenantContext
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.domain.ReportVersion
import com.labos.reporting.internal.domain.ReportVersionStatus
import com.labos.reporting.internal.domain.VersionReference
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** What a signed version's verification page says of it (guide §10.6). */
enum class VerifiedStatus(
    val code: String,
) {
    /** The report as signed, and still its current version. */
    VALID("valid"),

    /** An amendment of an earlier version, and now the current one. */
    AMENDED("amended"),

    /** An amendment replaced it: the page leads to the current version. */
    SUPERSEDED("superseded"),
}

/** A signed version as its verification page shows it, and the current version when another replaced it. */
data class VerifiedVersion(
    val version: ReportVersion,
    val status: VerifiedStatus,
    val current: VersionReference?,
)

/**
 * Finds the signed version a report's QR code names, for anyone who holds the report (REQ-REPT-009,
 * ADR-048). It checks no permission, as the page needs no sign-in: the reference names one version,
 * and the page shows only its summary, never the report. It runs for the reference's lab, which the
 * request's filter set, so row-level security limits it to that lab's versions.
 */
@Service
internal class VerifyReports(
    private val versions: ReportVersionRepository,
) {
    @Transactional(readOnly = true)
    fun find(reference: VersionReference): VerifiedVersion? {
        if (TenantContext.currentOrNull() != reference.tenantId) return null
        val version = versions.find(reference.versionId) ?: return null
        val current = versions.ofReport(version.reportId).lastOrNull { it.status == ReportVersionStatus.AUTHORISED }
        val status =
            when {
                version.status == ReportVersionStatus.SUPERSEDED -> VerifiedStatus.SUPERSEDED
                version.number > 1 -> VerifiedStatus.AMENDED
                else -> VerifiedStatus.VALID
            }
        val newer = current?.takeIf { status == VerifiedStatus.SUPERSEDED }?.let { VersionReference(reference.tenantId, it.id) }
        return VerifiedVersion(version, status, newer)
    }
}
