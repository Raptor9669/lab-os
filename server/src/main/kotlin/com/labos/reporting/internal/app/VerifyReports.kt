package com.labos.reporting.internal.app

import com.labos.platform.TenantContext
import com.labos.reporting.internal.db.ReportRepository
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
    /** The report as signed in full, and still its current version. */
    VALID("valid"),

    /** The current version, signed while some of the report's tests were still to come (ADR-076). */
    INTERIM("interim"),

    /** An amendment of an earlier version, signed in full, and now the current one. */
    AMENDED("amended"),

    /** The current version, which the lab is correcting: nobody should rely on it until the new one is signed (ADR-073). */
    BEING_AMENDED("being-amended"),

    /** A later version replaced it: the page leads to the current version. */
    SUPERSEDED("superseded"),

    /** The lab voided it: it should never have been signed (ADR-141). */
    VOIDED("voided"),
    ;

    /** Whether the page warns against relying on the version. */
    val caution: Boolean get() = this == BEING_AMENDED || this == SUPERSEDED || this == VOIDED

    companion object {
        /**
         * What the page says of a version: [voided], [superseded] by a later one, the current one while the lab
         * is [beingAmended], an [interim], or an [amendment]. An interim says so even when it is an
         * amendment too: its reader must know that tests are still to come.
         */
        fun of(
            superseded: Boolean,
            beingAmended: Boolean,
            interim: Boolean,
            amendment: Boolean,
            voided: Boolean,
        ): VerifiedStatus =
            when {
                voided -> VOIDED
                superseded -> SUPERSEDED
                beingAmended -> BEING_AMENDED
                interim -> INTERIM
                amendment -> AMENDED
                else -> VALID
            }
    }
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
    private val reports: ReportRepository,
) {
    @Transactional(readOnly = true)
    fun find(reference: VersionReference): VerifiedVersion? {
        if (TenantContext.currentOrNull() != reference.tenantId) return null
        val version = versions.find(reference.versionId) ?: return null
        val current = versions.ofReport(version.reportId).lastOrNull { it.status == ReportVersionStatus.AUTHORISED }
        val status =
            VerifiedStatus.of(
                superseded = version.status == ReportVersionStatus.SUPERSEDED,
                beingAmended = reports.find(version.reportId)?.amendment != null,
                interim = version.interim,
                amendment = version.amendmentReason != null,
                voided = version.status == ReportVersionStatus.VOIDED,
            )
        val newer =
            current?.takeIf {
                status == VerifiedStatus.SUPERSEDED || status == VerifiedStatus.VOIDED
            }?.let { VersionReference(reference.tenantId, it.id) }
        return VerifiedVersion(version, status, newer)
    }
}
