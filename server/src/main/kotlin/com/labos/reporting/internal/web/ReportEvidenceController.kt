package com.labos.reporting.internal.web

import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.app.DrawReportEvidence
import com.labos.reporting.internal.app.VersionEvidence
import com.labos.reporting.internal.web.api.EvidenceApi
import com.labos.reporting.internal.web.api.model.EvidenceAnchor
import com.labos.reporting.internal.web.api.model.EvidenceCertificate
import com.labos.reporting.internal.web.api.model.EvidenceEvent
import com.labos.reporting.internal.web.api.model.ReportEvidence
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.HexFormat
import java.util.UUID

/** The data for an evidence certificate (contract: contracts/openapi/reporting/reporting.yaml, ADR-118). */
@RestController
internal class ReportEvidenceController(
    private val evidence: DrawReportEvidence,
) : EvidenceApi {
    @Requires(ReportingPermissions.DRAW_EVIDENCE, Purpose.STATUTORY)
    override fun getReportEvidence(
        reportId: UUID,
        versionId: UUID,
    ): ResponseEntity<ReportEvidence> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(evidence.draw(ReportId(reportId), ReportVersionId(versionId)).toView())

    private fun VersionEvidence.toView(): ReportEvidence =
        ReportEvidence(
            labName = version.summary.labName,
            siteName = version.summary.siteName,
            visitNumber = visitNumber,
            versionNumber = version.number,
            signatory = version.summary.signatoryName,
            signedAt = version.signedAt.atUtc(),
            template = "${version.templateId} ${version.templateVersion}",
            fileName = version.file.key.substringAfterLast('/'),
            sizeBytes = version.sizeBytes,
            algorithm = ReportEvidence.Algorithm.SHA256,
            hashAtSigning = hex(version.sha256),
            hashNow = hex(sha256Now),
            unchanged = unchanged,
            certificate =
                EvidenceCertificate(
                    subject = certificate.certificate.subjectX500Principal.name,
                    issuer = certificate.certificate.issuerX500Principal.name,
                    serialNumber = certificate.certificate.serialNumber.toString(HEX),
                    validFrom =
                        certificate.certificate.notBefore
                            .toInstant()
                            .atUtc(),
                    validUntil =
                        certificate.certificate.notAfter
                            .toInstant()
                            .atUtc(),
                    fingerprint = certificate.fingerprint,
                ),
            events =
                history.events.map {
                    EvidenceEvent(
                        occurredAt = it.occurredAt.atUtc(),
                        action = it.action,
                        actorName = it.actor?.let(names::get),
                        seq = it.seal?.seq,
                        hash = it.seal?.hash,
                        intact = it.seal?.intact,
                    )
                },
            drawnAt = drawnAt.atUtc(),
            drawnByName = drawnBy,
            anchor = history.anchor?.let { EvidenceAnchor(it.seq, it.hash, it.anchoredAt.atUtc()) },
        )

    private fun hex(bytes: ByteArray): String = HexFormat.of().formatHex(bytes)

    private companion object {
        const val HEX = 16
    }
}
