package com.labos.reporting.internal.app

import com.labos.orders.Visits
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditHistory
import com.labos.platform.AuditLog
import com.labos.platform.AuditedRecord
import com.labos.platform.FileStore
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.db.SigningCertificateRepository
import com.labos.reporting.internal.domain.ReportVersion
import com.labos.reporting.internal.domain.SigningCertificate
import com.labos.reporting.internal.domain.sha256
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/** What Lab OS can show of a signed version for a certificate under §63 of the Bharatiya Sakshya Adhiniyam, 2023. */
internal data class VersionEvidence(
    val version: ReportVersion,
    val visitNumber: String,
    val certificate: SigningCertificate,
    /** SHA-256 of the file as it is in storage now, to compare with the version's own from its signing. */
    val sha256Now: ByteArray,
    val history: AuditedRecord,
    val names: Map<UserId, String>,
    val drawnAt: Instant,
    val drawnBy: String?,
) {
    val unchanged: Boolean get() = sha256Now.contentEquals(version.sha256)

    override fun equals(other: Any?): Boolean = this === other

    override fun hashCode(): Int = System.identityHashCode(this)
}

/**
 * Draws the data for an evidence certificate (REQ-REPT-036, ADR-118): the signed file's hash at its
 * signing and now, who signed it with what, and every audit event of the report. It holds no result
 * and names no patient, so a sensitive report's evidence is drawn like any other's. Each drawing
 * is audited.
 */
@Service
internal class DrawReportEvidence(
    private val policy: Policy,
    private val reports: ReportRepository,
    private val versions: ReportVersionRepository,
    private val certificates: SigningCertificateRepository,
    private val visits: Visits,
    private val files: FileStore,
    private val history: AuditHistory,
    private val staff: StaffNames,
    private val auditLog: AuditLog,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    fun draw(
        id: ReportId,
        versionId: ReportVersionId,
    ): VersionEvidence {
        policy.require(ReportingPermissions.DRAW_EVIDENCE, Purpose.STATUTORY)
        val (version, visitNumber) = checkNotNull(transactions.execute { signed(id, versionId) })
        // Read outside a transaction, so no connection waits on storage.
        val now = sha256(files.read(version.file))
        return checkNotNull(
            transactions.execute {
                val drawnBy = checkNotNull(ActorContext.current().userId) { "Only staff draw evidence" }
                val audited = history.of(TrackReports.ENTITY, id.value)
                val names = staff.of(audited.events.mapNotNull { it.actor }.toSet() + drawnBy)
                auditLog.record(
                    AuditEntry(
                        "reporting.report.evidence-drawn",
                        TrackReports.ENTITY,
                        id.value,
                        Purpose.STATUTORY,
                        mapOf("version" to versionId.value, "unchanged" to now.contentEquals(version.sha256)),
                    ),
                )
                val certificate = checkNotNull(certificates.find(version.certificateId)) { "A signed version keeps its certificate" }
                VersionEvidence(version, visitNumber, certificate, now, audited, names, clock.nowMicros(), names[drawnBy])
            },
        )
    }

    private fun signed(
        id: ReportId,
        versionId: ReportVersionId,
    ): Pair<ReportVersion, String> {
        val report =
            reports.find(id)?.takeIf { policy.allows(ReportingPermissions.DRAW_EVIDENCE, it.siteId) } ?: throw ResourceNotFound("report")
        val version = versions.find(versionId)?.takeIf { it.reportId == report.id } ?: throw ResourceNotFound("report version")
        val visit = checkNotNull(visits.find(setOf(report.visitId))[report.visitId]) { "A report's visit is the lab's" }
        return version to visit.number
    }
}
