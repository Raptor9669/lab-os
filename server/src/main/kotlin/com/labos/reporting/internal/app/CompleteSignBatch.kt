package com.labos.reporting.internal.app

import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.FileKind
import com.labos.platform.FileStore
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.PresenceRule
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.RetentionSchedule
import com.labos.platform.StaffRegistry
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.events.ReportAuthorised
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.db.SignBatchRepository
import com.labos.reporting.internal.db.SigningCertificateRepository
import com.labos.reporting.internal.domain.InvalidSignBatch
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportContent
import com.labos.reporting.internal.domain.ReportFormat
import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.domain.ReportStatus
import com.labos.reporting.internal.domain.ReportTemplate
import com.labos.reporting.internal.domain.ReportVersion
import com.labos.reporting.internal.domain.ReportVersionStatus
import com.labos.reporting.internal.domain.SignBatch
import com.labos.reporting.internal.domain.SignBatchClosed
import com.labos.reporting.internal.domain.SignBatchItem
import com.labos.reporting.internal.domain.SignBatchStatus
import com.labos.reporting.internal.domain.SignatoryNotRegistered
import com.labos.reporting.internal.domain.SignatureInvalid
import com.labos.reporting.internal.domain.SigningCertificate
import com.labos.reporting.internal.domain.SigningCertificateChanged
import com.labos.reporting.internal.domain.SigningEvidence
import com.labos.reporting.internal.domain.VerificationSummary
import com.labos.reporting.internal.domain.sha256
import com.labos.reporting.internal.signing.PadesSigner
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Duration
import java.time.ZoneOffset
import java.util.HexFormat
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore

/** The token's signature of one report in a batch. */
data class ReportSignature(
    val reportId: ReportId,
    val signature: ByteArray,
) {
    override fun toString(): String = "ReportSignature($reportId)"
}

/** What a completed batch did: the reports it authorised, and those that changed after it was made, to choose again. */
data class CompletedSignBatch(
    val authorised: List<AuthorisedReport>,
    val changed: List<ReportId>,
) {
    data class AuthorisedReport(
        val reportId: ReportId,
        val versionId: ReportVersionId,
    )
}

/**
 * Takes the token's signatures for a batch (implementation guide §10.4, ADR-048, ADR-049). The batch
 * must be open, the signatory's, sent by the helper it went to, and signed with its certificate, and
 * every signature must be that certificate's signature of what the batch asked for: otherwise nothing
 * is signed. A report whose content changed after the batch was made isn't signed, as the signatory
 * didn't see it, nor one whose site has since come to need presence the batch didn't show; the rest
 * are. Each is then made a PAdES-B-LTA document, with a timestamp and every certificate's revocation
 * data, kept in write-once storage until its retention ends, and the report authorised, with the
 * helper and the evidence of presence recorded on its version. A batch the helper didn't sign, or
 * whose signatures the server refused, closes with the reason.
 */
@Service
internal class CompleteSignBatch(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val batches: SignBatchRepository,
    private val certificates: SigningCertificateRepository,
    private val reports: ReportRepository,
    private val versions: ReportVersionRepository,
    private val contents: ReportContents,
    private val signer: PadesSigner,
    private val files: FileStore,
    private val retention: RetentionSchedule,
    private val registry: StaffRegistry,
    private val events: ApplicationEventPublisher,
    private val auditLog: AuditLog,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    fun complete(
        batchId: UUID,
        certificate: X509Certificate,
        signatures: List<ReportSignature>,
    ): CompletedSignBatch {
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.AUTHORISE, Purpose.CARE)
        val signatory = checkNotNull(ActorContext.current().userId) { "Only a person signs reports" }
        val (batch, registered) = openBatch(batchId, signatory, certificate)
        val byReport = matched(batch, signatures)
        val valid = batch.items.all { signer.isSignatureOf(it.toBeSigned, byReport.getValue(it.reportId), certificate) }
        if (!valid) throw SignatureInvalid()

        val (name, unchanged) =
            checkNotNull(
                readOnly.execute {
                    val profile = registry.profile(signatory) ?: throw SignatoryNotRegistered()
                    profile.registeredName to batch.items.associateWith(::unchangedContent)
                },
            )
        val by = Signer(registered, name)
        val signed =
            inParallel(unchanged.entries.filter { it.value != null }) { (item, content) ->
                signedVersion(batch, by, item, checkNotNull(content), byReport.getValue(item.reportId))
            }
        val authorised = checkNotNull(transactions.execute { authorise(batch, signed) })
        return CompletedSignBatch(
            authorised = authorised.map { CompletedSignBatch.AuthorisedReport(it.reportId, it.id) },
            changed = batch.items.map { it.reportId } - authorised.map { it.reportId }.toSet(),
        )
    }

    /** [batchId], if it is [signatory]'s, still open, and for [certificate] as the one they have in use; with that certificate. */
    private fun openBatch(
        batchId: UUID,
        signatory: UserId,
        certificate: X509Certificate,
    ): Pair<SignBatch, SigningCertificate> {
        val (batch, registered, inUse) =
            checkNotNull(
                readOnly.execute {
                    val found = batches.find(batchId)?.takeIf { it.signatoryId == signatory } ?: throw ResourceNotFound("sign batch")
                    val registered = checkNotNull(certificates.find(found.certificateId)) { "A batch's certificate is the lab's" }
                    Triple(found, registered, certificates.active(signatory)?.id == registered.id)
                },
            )
        val expired = !clock.instant().isBefore(batch.expiresAt)
        if (expired) lapse(batch.id)
        if (batch.status != SignBatchStatus.OPEN || expired) throw SignBatchClosed()
        if (batch.helperId != ActorContext.current().deviceId) throw ResourceNotFound("sign batch")
        if (registered.certificate != certificate || !inUse) throw SigningCertificateChanged()
        return batch to registered
    }

    /** Where [batchId], one of the signatory's, stands; null when they have no such batch. */
    fun status(batchId: UUID): SignBatchStatus? =
        readOnly.execute {
            batches.find(batchId)?.takeIf { it.signatoryId == ActorContext.current().userId }?.status
        }

    /**
     * Closes [batchId], one the signatory's helper was sent, as [status] for [reason], if it is still
     * open: the helper didn't sign it, or the server refused what it sent. [detail] is what the helper
     * said, kept in the audit trail only.
     */
    fun close(
        batchId: UUID,
        status: SignBatchStatus,
        reason: String,
        detail: String? = null,
    ) {
        require(status == SignBatchStatus.DECLINED || status == SignBatchStatus.FAILED) {
            "Only a declined or failed batch closes with a reason"
        }
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.AUTHORISE, Purpose.CARE)
        val actor = ActorContext.current()
        transactions.executeWithoutResult {
            val open =
                batches.lock(batchId)?.takeIf { it.signatoryId == actor.userId && it.helperId == actor.deviceId }
                    ?: throw ResourceNotFound("sign batch")
            if (open.status != SignBatchStatus.OPEN) return@executeWithoutResult
            batches.close(open.id, status, clock.nowMicros(), open.version, reason)
            val audited = listOfNotNull("reason" to reason, detail?.let { "detail" to it.take(MAX_DETAIL_LENGTH) }).toMap()
            auditLog.record(AuditEntry("reporting.sign-batch.${status.code}", PrepareSignBatch.ENTITY, open.id, Purpose.CARE, audited))
        }
    }

    /** Closes [batchId] as lapsed if it is still open, clearing its PDFs: its signatures didn't come in time. */
    fun lapse(batchId: UUID) {
        transactions.executeWithoutResult {
            val open = batches.lock(batchId)?.takeIf { it.status == SignBatchStatus.OPEN } ?: return@executeWithoutResult
            batches.close(open.id, SignBatchStatus.LAPSED, clock.nowMicros(), open.version)
            auditLog.record(AuditEntry("reporting.sign-batch.lapsed", PrepareSignBatch.ENTITY, open.id, Purpose.CARE))
        }
    }

    /** Each of [batch]'s reports' signature, when [signatures] gives exactly one for each. */
    private fun matched(
        batch: SignBatch,
        signatures: List<ReportSignature>,
    ): Map<ReportId, ByteArray> {
        val byReport = signatures.associate { it.reportId to it.signature }
        if (byReport.size != signatures.size || byReport.keys != batch.items.map { it.reportId }.toSet()) {
            throw InvalidSignBatch(listOf(FieldError("signatures", "Mismatch")))
        }
        return byReport
    }

    /**
     * [item]'s report's content, if it still prints what the signatory signed and is still to sign,
     * and its site doesn't now need the presence the batch didn't show.
     */
    private fun unchangedContent(item: SignBatchItem): ReportContent? {
        val report = checkNotNull(reports.find(item.reportId)) { "A batch's report is the lab's" }
        if (!signable(report) || report.version != item.reportVersion) return null
        val content = contents.of(report)
        if (item.presence == null && presenceRuleOf(content) == PresenceRule.ON_SITE) return null
        return content.takeIf { contents.hash(it).contentEquals(item.contentHash) }
    }

    private fun presenceRuleOf(content: ReportContent): PresenceRule = content.rules.signatories?.presenceRule ?: PresenceRule.RECORDED

    /**
     * [work] on each of [entries], a few at a time (guide §10.4: timestamps are requested in
     * parallel), each for the current tenant, in [entries]' order. The first failure fails them all.
     */
    private fun <T, R> inParallel(
        entries: List<T>,
        work: (T) -> R,
    ): List<R> {
        val tenant = TenantContext.current()
        val permits = Semaphore(PARALLEL_EMBEDDING)
        return Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            entries
                .map { entry ->
                    executor.submit<R> {
                        permits.acquire()
                        try {
                            TenantContext.runAs(tenant) { work(entry) }
                        } finally {
                            permits.release()
                        }
                    }
                }.map { future ->
                    try {
                        future.get()
                    } catch (failure: ExecutionException) {
                        throw failure.cause ?: failure
                    }
                }
        }
    }

    /** Who signs: their certificate, and the name the staff registry records for them, which the report prints. */
    private data class Signer(
        val certificate: SigningCertificate,
        val registeredName: String,
    )

    private fun signedVersion(
        batch: SignBatch,
        by: Signer,
        item: SignBatchItem,
        content: ReportContent,
        signature: ByteArray,
    ): ReportVersion {
        val document = checkNotNull(item.document) { "An open batch keeps its documents" }
        val certificate = by.certificate
        val pdf = signer.embed(document, certificate.chain, batch.signingTime, signature)
        val hash = sha256(pdf)
        val retainUntil = batch.signingTime.atOffset(ZoneOffset.UTC).plus(retention.keptFor(RETENTION_KEY)).toInstant()
        // The timestamp makes each signed PDF unique, so a retry stores its own file beside an earlier attempt's.
        val name = "${item.versionId}-${HexFormat.of().formatHex(hash)}.pdf"
        val file = files.store(REPORTS, name, pdf, retainUntil)
        val model = ReportModel.of(content, preview = false)
        val report = content.report
        val amendment = report.amendment
        return ReportVersion(
            id = item.versionId,
            reportId = item.reportId,
            number = (amendment?.replaces ?: report.interimVersion)?.plus(1) ?: 1,
            status = ReportVersionStatus.AUTHORISED,
            contentHash = item.contentHash,
            templateId = ReportTemplate.GENERAL.id,
            templateVersion = ReportTemplate.GENERAL.version,
            configurationHash = contents.configurationHash(content),
            file = file,
            sha256 = hash,
            sizeBytes = pdf.size,
            signedBy = batch.signatoryId,
            certificateId = certificate.id,
            signedAt = batch.signingTime,
            retainUntil = retainUntil,
            summary =
                VerificationSummary(
                    labName = model.lab.name,
                    siteName = model.lab.site,
                    patientInitials = ReportFormat.initials(content.visit.patientName),
                    patientAge = model.patient.age,
                    patientSex = model.patient.sex,
                    testNames = model.tests.map { it.name },
                    signatoryName = by.registeredName,
                ),
            evidence = SigningEvidence(checkNotNull(batch.helperId) { "A batch goes to a helper" }, presenceRuleOf(content), item.presence),
            amendmentReason = amendment?.reason,
            interim = report.status == ReportStatus.DRAFT,
            followsInterim = report.interimVersion != null,
        )
    }

    /**
     * Whether [report] is still one a batch signs: ready, or a draft that may be signed as an interim
     * (ADR-076). Which of the two it was when the batch was made is held by the report's row version.
     */
    private fun signable(report: Report): Boolean = report.status == ReportStatus.READY || report.interimSignable

    /** Records [signed] and authorises their reports, each only if it hasn't moved since; then closes [batch]. */
    private fun authorise(
        batch: SignBatch,
        signed: List<ReportVersion>,
    ): List<ReportVersion> {
        val open =
            batches.lock(batch.id)?.takeIf { it.status == SignBatchStatus.OPEN && it.version == batch.version } ?: throw SignBatchClosed()
        val now = clock.nowMicros()
        val items = open.items.associateBy { it.reportId }
        val authorised =
            signed.filter { version ->
                val report = checkNotNull(reports.lock(version.reportId)) { "A batch's report is the lab's" }
                val unmoved = signable(report) && report.version == items.getValue(version.reportId).reportVersion
                if (unmoved) {
                    // An amendment's version replaces the one signed before it (ADR-073), and any version an interim (ADR-076).
                    if (version.number > 1) versions.ofReport(report.id).lastOrNull()?.let { versions.supersede(it.id) }
                    versions.insert(version, now)
                    items.getValue(version.reportId).model?.let { versions.insertModel(version.id, it) }
                    if (version.interim) {
                        reports.signInterim(report.id, version.number, version.signedAt, report.version)
                    } else {
                        reports.authorise(report.id, version.signedAt, report.version)
                    }
                    auditLog.record(
                        AuditEntry(
                            "reporting.report.authorised",
                            TrackReports.ENTITY,
                            report.id.value,
                            Purpose.CARE,
                            listOfNotNull(
                                "version" to version.id.value,
                                "batch" to batch.id,
                                "certificate" to version.certificateId,
                                "interim" to version.interim,
                                version.evidence?.let { "helper" to it.helperId.value },
                                version.evidence?.let { "presenceRule" to it.presenceRule.code },
                                version.evidence?.presence?.let { "presenceAgent" to it.agentId.value },
                            ).toMap(),
                        ),
                    )
                    events.publishEvent(ReportAuthorised(Ids.new(), TenantContext.current(), now, report.id, version.id, report.visitId))
                }
                unmoved
            }
        batches.close(open.id, SignBatchStatus.COMPLETED, now, open.version)
        auditLog.record(
            AuditEntry(
                "reporting.sign-batch.completed",
                PrepareSignBatch.ENTITY,
                open.id,
                Purpose.CARE,
                mapOf("authorised" to authorised.size, "changed" to open.items.size - authorised.size),
            ),
        )
        if (authorised.size <
            open.items.size
        ) {
            log.info("Sign batch {}: {} reports changed after it was made", open.id, open.items.size - authorised.size)
        }
        return authorised
    }

    private companion object {
        const val RETENTION_KEY = "reports"

        /** How many reports are embedded at once: each waits mostly on the time-stamping service. */
        const val PARALLEL_EMBEDDING = 8
        const val MAX_DETAIL_LENGTH = 500
        val REPORTS = FileKind("reports")
        val log = LoggerFactory.getLogger(CompleteSignBatch::class.java)
    }
}

/** Lapses a batch its signatures didn't come for in time, clearing its PDFs, as the system in its tenant. */
@Service
internal class LapseSignBatch(
    private val complete: CompleteSignBatch,
) {
    fun lapse(
        tenant: TenantId,
        batchId: UUID,
    ) = TenantContext.runAs(tenant) { ActorContext.runAs(Actor.SYSTEM) { complete.lapse(batchId) } }
}

@Configuration(proxyBeanMethods = false)
internal class SignBatchLapseConfiguration {
    @Bean(SignBatchLapse.TASK_BEAN)
    fun signBatchLapseTask(lapse: LapseSignBatch): OneTimeTask<Void> =
        Tasks
            .oneTime(SignBatchLapse.TASK_NAME)
            .onFailure(FailureHandler.OnFailureRetryLater<Void>(RETRY_DELAY))
            .execute { instance, _ ->
                val (tenant, batch) = SignBatchLapse.parse(instance.id)
                lapse.lapse(tenant, batch)
            }

    private companion object {
        val RETRY_DELAY: Duration = Duration.ofMinutes(1)
    }
}
