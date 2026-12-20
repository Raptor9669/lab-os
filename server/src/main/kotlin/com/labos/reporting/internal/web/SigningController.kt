package com.labos.reporting.internal.web

import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.ResourceNotFound
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.reporting.ReportId
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.app.CoSignings
import com.labos.reporting.internal.app.FindReports
import com.labos.reporting.internal.app.FindSignBatches
import com.labos.reporting.internal.app.PrepareSignBatch
import com.labos.reporting.internal.app.SignBatchView
import com.labos.reporting.internal.web.api.SigningApi
import com.labos.reporting.internal.web.api.model.AuthorisedReport
import com.labos.reporting.internal.web.api.model.CoSignatoryList
import com.labos.reporting.internal.web.api.model.CoSigningCancellation
import com.labos.reporting.internal.web.api.model.NewSignBatch
import com.labos.reporting.internal.web.api.model.ReportDetails
import com.labos.reporting.internal.web.api.model.SignBatch
import com.labos.reporting.internal.web.api.model.SignBatchStatus
import com.labos.reporting.internal.web.api.model.SigningCertificate
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Signing through the signatory's helper (contract: contracts/openapi/reporting/reporting.yaml, ADR-049). */
@RestController
internal class SigningController(
    private val prepare: PrepareSignBatch,
    private val find: FindSignBatches,
    private val reports: FindReports,
    private val coSignings: CoSignings,
    private val idempotency: Idempotency,
) : SigningApi {
    @Requires(ReportingPermissions.AUTHORISE, Purpose.CARE)
    override fun authoriseReports(
        idempotencyKey: UUID,
        newSignBatch: NewSignBatch,
    ): ResponseEntity<SignBatch> =
        idempotency
            .execute(idempotencyKey, AUTHORISE, newSignBatch) {
                val prepared =
                    prepare.prepare(
                        newSignBatch.reports.map(::ReportId),
                        interim = newSignBatch.interim == true,
                        coSignatories = newSignBatch.coSignatories.orEmpty().map(::UserId),
                    )
                IdempotentResponse.created(find.batch(prepared.id).toView())
            }.toResponseEntity()

    @Requires(ReportingPermissions.AUTHORISE, Purpose.CARE)
    override fun getSignBatch(batchId: UUID): ResponseEntity<SignBatch> = ResponseEntity.ok(find.batch(batchId).toView())

    @Requires(ReportingPermissions.AUTHORISE, Purpose.CARE)
    override fun listCoSignatories(): ResponseEntity<CoSignatoryList> =
        ResponseEntity.ok(CoSignatoryList(reports.coSignatories().map { it.toCoSignatory() }))

    @Requires(ReportingPermissions.AUTHORISE, Purpose.CARE)
    override fun cancelCoSigning(
        reportId: UUID,
        idempotencyKey: UUID,
        coSigningCancellation: CoSigningCancellation,
    ): ResponseEntity<ReportDetails> =
        idempotency
            .execute(idempotencyKey, CANCEL_CO_SIGNING, mapOf("report" to reportId, "cancellation" to coSigningCancellation)) {
                coSignings.cancel(ReportId(reportId), coSigningCancellation.reason)
                IdempotentResponse.ok(reports.details(ReportId(reportId)).toDetails())
            }.toResponseEntity()

    @Requires(ReportingPermissions.AUTHORISE, Purpose.CARE)
    override fun getMySigningCertificate(): ResponseEntity<SigningCertificate> {
        val registered = find.certificate() ?: throw ResourceNotFound("signing certificate")
        val certificate = registered.certificate
        return ResponseEntity.ok(
            SigningCertificate(
                subject = certificate.subjectX500Principal.name,
                issuer = certificate.issuerX500Principal.name,
                serialNumber = certificate.serialNumber.toString(HEX),
                notBefore = certificate.notBefore.toInstant().atUtc(),
                notAfter = certificate.notAfter.toInstant().atUtc(),
                fingerprint = registered.fingerprint,
                registeredAt = registered.registeredAt.atUtc(),
            ),
        )
    }

    private fun SignBatchView.toView(): SignBatch =
        SignBatch(
            id = batch.id,
            status = SignBatchStatus.forValue(batch.status.code),
            reportCount = batch.items.size,
            checksum = checksum,
            expiresAt = batch.expiresAt.atUtc(),
            authorised = authorised.map { AuthorisedReport(it.reportId.value, it.versionId.value) },
            changed = changed.map { it.value },
            awaitingCoSignature = awaitingCoSignature.map { it.value },
            reason = batch.reason,
        )

    private companion object {
        const val AUTHORISE = "reporting.sign-batches.create"
        const val CANCEL_CO_SIGNING = "reporting.co-signings.cancel"
        const val HEX = 16
    }
}
