package com.labos.reporting.internal.app

import com.labos.connect.protocol.SignChecksum
import com.labos.platform.ActorContext
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.reporting.ReportId
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.db.SignBatchRepository
import com.labos.reporting.internal.db.SigningCertificateRepository
import com.labos.reporting.internal.domain.SignBatch
import com.labos.reporting.internal.domain.SignBatchStatus
import com.labos.reporting.internal.domain.SigningCertificate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** A sign batch as its signatory follows it in the staff web (ADR-049). */
data class SignBatchView(
    val batch: SignBatch,
    /** As the helper shows it beside its PIN prompt. */
    val checksum: String,
    /** The reports it authorised, with their versions; empty until it completes. */
    val authorised: List<CompletedSignBatch.AuthorisedReport>,
    /** The reports that changed after it was made, and weren't signed, once it completes. */
    val changed: List<ReportId>,
)

/** What a signatory sees of their own signing: their batches and their certificate (REQ-REPT-007, REQ-REPT-010). */
@Service
internal class FindSignBatches(
    private val policy: Policy,
    private val batches: SignBatchRepository,
    private val versions: ReportVersionRepository,
    private val certificates: SigningCertificateRepository,
) {
    /** The signatory's batch [id]: another's is no batch of theirs. */
    @Transactional(readOnly = true)
    fun batch(id: UUID): SignBatchView {
        policy.require(ReportingPermissions.AUTHORISE, Purpose.CARE)
        val batch = batches.find(id)?.takeIf { it.signatoryId == ActorContext.current().userId } ?: throw ResourceNotFound("sign batch")
        return view(batch)
    }

    /** The certificate the signatory signs with, or null when they have registered none. */
    @Transactional(readOnly = true)
    fun certificate(): SigningCertificate? {
        policy.require(ReportingPermissions.AUTHORISE, Purpose.CARE)
        return certificates.active(checkNotNull(ActorContext.current().userId) { "Only a person signs reports" })
    }

    fun view(batch: SignBatch): SignBatchView {
        val signed = if (batch.status == SignBatchStatus.COMPLETED) versions.existing(batch.items.map { it.versionId }) else emptySet()
        val (authorised, changed) = batch.items.partition { it.versionId in signed }
        return SignBatchView(
            batch = batch,
            checksum = SignChecksum.shown(batch.checksum),
            authorised = authorised.map { CompletedSignBatch.AuthorisedReport(it.reportId, it.versionId) },
            changed = if (batch.status == SignBatchStatus.COMPLETED) changed.map { it.reportId } else emptyList(),
        )
    }
}
