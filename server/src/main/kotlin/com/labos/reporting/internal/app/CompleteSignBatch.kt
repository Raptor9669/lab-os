package com.labos.reporting.internal.app

import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.labos.orders.OrderItemId
import com.labos.orders.OrderItems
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
import com.labos.reporting.internal.db.CoSigningRepository
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.db.SignBatchRepository
import com.labos.reporting.internal.db.SigningCertificateRepository
import com.labos.reporting.internal.domain.CoSignature
import com.labos.reporting.internal.domain.CoSigning
import com.labos.reporting.internal.domain.CoSigningStatus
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
import java.time.Instant
import java.time.ZoneOffset
import java.util.HexFormat
import java.util.UUID

/** The token's signature of one report in a batch. */
data class ReportSignature(
    val reportId: ReportId,
    val signature: ByteArray,
) {
    override fun toString(): String = "ReportSignature($reportId)"
}

/**
 * What a completed batch did: the reports it authorised, those it signed that now wait for a
 * co-signature (ADR-106), and those that changed after it was made, to choose again.
 */
data class CompletedSignBatch(
    val authorised: List<AuthorisedReport>,
    val changed: List<ReportId>,
    val awaitingCoSignature: List<ReportId> = emptyList(),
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
 * helper and the evidence of presence recorded on its version. A report others co-sign (ADR-106) is
 * authorised by the last of their signatures: until then its PDF, with the signatures given so far,
 * waits in its co-signing. A batch the helper didn't sign, or whose signatures the server refused,
 * closes with the reason.
 */
@Service
internal class CompleteSignBatch(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val batches: SignBatchRepository,
    private val certificates: SigningCertificateRepository,
    private val reports: ReportRepository,
    private val versions: ReportVersionRepository,
    private val coSignings: CoSigningRepository,
    private val handovers: Handovers,
    private val contents: ReportContents,
    private val signer: PadesSigner,
    private val files: FileStore,
    private val retention: RetentionSchedule,
    private val registry: StaffRegistry,
    private val orderItems: OrderItems,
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
                    profile.registeredName to batch.items.associateWith { unchanged(it, signatory) }
                },
            )
        val by = Signer(registered, name)
        val signed =
            Parallel.map(unchanged.entries.mapNotNull { (item, found) -> found?.let { item to it } }, PARALLEL_EMBEDDING) { (item, found) ->
                signed(batch, by, item, found, byReport.getValue(item.reportId))
            }
        // The tests each signed version carries: those validated in the content that was hashed and signed.
        val carried =
            unchanged.entries.associate { (item, found) ->
                item.reportId to found?.content?.tests.orEmpty().filter { it.validated }.map { it.item.id }
            }
        val outcome = checkNotNull(transactions.execute { record(batch, signed, carried) })
        return CompletedSignBatch(
            authorised = outcome.authorised.map { CompletedSignBatch.AuthorisedReport(it.reportId, it.id) },
            changed = batch.items.map { it.reportId } - outcome.authorised.map { it.reportId }.toSet() - outcome.awaiting.toSet(),
            awaitingCoSignature = outcome.awaiting,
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
     * [item]'s report as it stands, if it still prints what [signatory] signed and is still to sign,
     * its site doesn't now need the presence the batch didn't show, and, where the signature
     * continues a co-signing, that still stands and waits for them.
     */
    private fun unchanged(
        item: SignBatchItem,
        signatory: UserId,
    ): Unchanged? {
        val report = checkNotNull(reports.find(item.reportId)) { "A batch's report is the lab's" }
        if (!signable(report) || report.version != item.reportVersion) return null
        val coSigning = item.coSigningId?.let(coSignings::find)
        if (item.coSigningId != null && (coSigning?.standsFor(report) != true || coSigning.waitingFor(signatory) == null)) return null
        val content = contents.of(report)
        if (item.presence == null && presenceRuleOf(content) == PresenceRule.ON_SITE) return null
        return Unchanged(content, coSigning).takeIf { contents.hash(content).contentEquals(item.contentHash) }
    }

    /** A report still as the batch signed it, with the co-signing the signature continues, if it does. */
    private data class Unchanged(
        val content: ReportContent,
        val coSigning: CoSigning?,
    )

    private fun presenceRuleOf(content: ReportContent): PresenceRule = content.rules.signatories?.presenceRule ?: PresenceRule.RECORDED

    /** Who signs: their certificate, and the name the staff registry records for them, which the report prints. */
    private data class Signer(
        val certificate: SigningCertificate,
        val registeredName: String,
    )

    /** [item]'s signature embedded in its PDF: a signed version, or a part of a co-signing others have still to sign. */
    private fun signed(
        batch: SignBatch,
        by: Signer,
        item: SignBatchItem,
        found: Unchanged,
        signature: ByteArray,
    ): Signed {
        val document = checkNotNull(item.document) { "An open batch keeps its documents" }
        val pdf = signer.embed(document, by.certificate.chain, batch.signingTime, signature)
        val evidence =
            SigningEvidence(checkNotNull(batch.helperId) { "A batch goes to a helper" }, presenceRuleOf(found.content), item.presence)
        val last = if (found.coSigning == null) item.shares == null else found.coSigning.waiting.size == 1
        return if (last) Signed.Whole(signedVersion(batch, by, item, found, pdf, evidence)) else Signed.Part(item, pdf, evidence)
    }

    /** What a signature made of its report. */
    private sealed interface Signed {
        val reportId: ReportId

        /** The report's signed version: its only signature, or the last of its co-signing. */
        data class Whole(
            val version: ReportVersion,
        ) : Signed {
            override val reportId: ReportId get() = version.reportId
        }

        /** A signature that starts or continues a co-signing, with the PDF as it now stands. */
        class Part(
            val item: SignBatchItem,
            val document: ByteArray,
            val evidence: SigningEvidence,
        ) : Signed {
            override val reportId: ReportId get() = item.reportId
        }
    }

    private fun signedVersion(
        batch: SignBatch,
        by: Signer,
        item: SignBatchItem,
        found: Unchanged,
        pdf: ByteArray,
        evidence: SigningEvidence,
    ): ReportVersion {
        val content = found.content
        val hash = sha256(pdf)
        val retainUntil = batch.signingTime.atOffset(ZoneOffset.UTC).plus(retention.keptFor(RETENTION_KEY)).toInstant()
        // The timestamp makes each signed PDF unique, so a retry stores its own file beside an earlier attempt's.
        val name = "${item.versionId}-${HexFormat.of().formatHex(hash)}.pdf"
        val file = files.store(REPORTS, name, pdf, retainUntil)
        val model = ReportModel.of(content, preview = false)
        val report = content.report
        // A co-signed version names its first signatory, then the others, as it prints them (ADR-106).
        val names = found.coSigning?.signatures?.map { it.share.name } ?: listOf(by.registeredName)
        return ReportVersion(
            id = item.versionId,
            reportId = item.reportId,
            number = content.nextVersion,
            status = ReportVersionStatus.AUTHORISED,
            contentHash = item.contentHash,
            templateId = ReportTemplate.GENERAL.id,
            templateVersion = ReportTemplate.GENERAL.version,
            configurationHash = contents.configurationHash(content),
            file = file,
            sha256 = hash,
            sizeBytes = pdf.size,
            signedBy = batch.signatoryId,
            certificateId = by.certificate.id,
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
                    signatoryName = names.first(),
                    coSignatoryNames = names.drop(1),
                ),
            evidence = evidence,
            amendmentReason = content.amendment?.reason,
            interim = report.status == ReportStatus.DRAFT,
            followsInterim = report.interimVersion != null,
            reissued = content.replacesVoided != null,
        )
    }

    /**
     * Whether [report] is still one a batch signs: ready, or a draft that may be signed as an interim
     * (ADR-076). Which of the two it was when the batch was made is held by the report's row version.
     */
    private fun signable(report: Report): Boolean = report.status == ReportStatus.READY || report.interimSignable

    /** What [record] did: the versions it authorised, and the reports now waiting for a co-signature. */
    private data class Outcome(
        val authorised: List<ReportVersion>,
        val awaiting: List<ReportId>,
    )

    /** Records each of [signed] whose report hasn't moved since, authorising those signed in full; then closes [batch]. */
    private fun record(
        batch: SignBatch,
        signed: List<Signed>,
        carried: Map<ReportId, List<OrderItemId>>,
    ): Outcome {
        val open =
            batches.lock(batch.id)?.takeIf { it.status == SignBatchStatus.OPEN && it.version == batch.version } ?: throw SignBatchClosed()
        val now = clock.nowMicros()
        val items = open.items.associateBy { it.reportId }
        val recorded =
            signed.filter { part ->
                val item = items.getValue(part.reportId)
                val report = checkNotNull(reports.lock(part.reportId)) { "A batch's report is the lab's" }
                val coSigning = coSignings.lockOpenOf(report.id)
                val unmoved = signable(report) && report.version == item.reportVersion && continues(item, coSigning, batch.signatoryId)
                if (unmoved) {
                    when (part) {
                        is Signed.Part -> coSign(batch, part, report, coSigning, now)
                        is Signed.Whole -> authorise(batch, part.version, report, coSigning, item, carried.getValue(report.id), now)
                    }
                }
                unmoved
            }
        batches.close(open.id, SignBatchStatus.COMPLETED, now, open.version)
        val outcome =
            Outcome(
                recorded.filterIsInstance<Signed.Whole>().map {
                    it.version
                },
                recorded.filterIsInstance<Signed.Part>().map { it.reportId },
            )
        val changed = open.items.size - recorded.size
        auditLog.record(
            AuditEntry(
                "reporting.sign-batch.completed",
                PrepareSignBatch.ENTITY,
                open.id,
                Purpose.CARE,
                mapOf("authorised" to outcome.authorised.size, "awaitingCoSignature" to outcome.awaiting.size, "changed" to changed),
            ),
        )
        if (changed > 0) log.info("Sign batch {}: {} reports changed after it was made", open.id, changed)
        return outcome
    }

    /**
     * Whether [item]'s signature fits [open], the report's open co-signing, if it has one: a signature
     * that continues a co-signing needs it open and waiting for [signatory]; any other signs afresh,
     * and replaces one the report has moved on from.
     */
    private fun continues(
        item: SignBatchItem,
        open: CoSigning?,
        signatory: UserId,
    ): Boolean = item.coSigningId == null || (open?.id == item.coSigningId && open.waitingFor(signatory) != null)

    /** Records [part]: the first signature of a co-signing it starts, or the next of [open], which then waits for the rest. */
    private fun coSign(
        batch: SignBatch,
        part: Signed.Part,
        report: Report,
        open: CoSigning?,
        now: Instant,
    ) {
        val item = part.item
        val shares = item.shares
        val coSigningId =
            if (shares == null) {
                val continued = checkNotNull(open) { "A signature that continues a co-signing has it open" }
                val mine = checkNotNull(continued.waitingFor(batch.signatoryId))
                coSignings.sign(continued.id, mine.signedBy(batch, part.evidence), part.document, report.version + 1)
                continued.id
            } else {
                // A co-signing the report moved on from gives way to the one starting now.
                open?.let { coSignings.close(it.id, CoSigningStatus.CANCELLED, now, CoSignings.CHANGED) }
                val started =
                    CoSigning(
                        id = Ids.new(),
                        reportId = report.id,
                        versionId = item.versionId,
                        reportVersion = report.version + 1,
                        contentHash = item.contentHash,
                        document = part.document,
                        model = item.model,
                        status = CoSigningStatus.OPEN,
                        signatures =
                            shares.mapIndexed { position, share ->
                                CoSignature(position, share).let { if (position == 0) it.signedBy(batch, part.evidence) else it }
                            },
                        startedAt = now,
                    )
                coSignings.insert(started)
                started.id
            }
        // The report's row version moves, so a batch made before this signature stops.
        reports.touch(report.id, report.version)
        auditLog.record(
            AuditEntry(
                if (shares == null) "reporting.report.co-signed" else "reporting.co-signing.started",
                TrackReports.ENTITY,
                report.id.value,
                Purpose.CARE,
                signingDetail(batch, item.versionId, part.evidence) + ("coSigning" to coSigningId),
            ),
        )
    }

    private fun CoSignature.signedBy(
        batch: SignBatch,
        evidence: SigningEvidence,
    ): CoSignature = copy(certificateId = batch.certificateId, signedAt = batch.signingTime, evidence = evidence)

    /** Records [version] and authorises [report]: signed by one signatory, or by the last of [open]'s (ADR-106). */
    private fun authorise(
        batch: SignBatch,
        version: ReportVersion,
        report: Report,
        open: CoSigning?,
        item: SignBatchItem,
        carried: List<OrderItemId>,
        now: Instant,
    ) {
        val evidence = checkNotNull(version.evidence) { "A version signed now has its evidence" }
        val completed = open?.takeIf { it.id == item.coSigningId }
        if (completed == null) {
            open?.let { coSignings.close(it.id, CoSigningStatus.CANCELLED, now, CoSignings.CHANGED) }
        } else {
            val mine = checkNotNull(completed.waitingFor(batch.signatoryId))
            coSignings.sign(completed.id, mine.signedBy(batch, evidence), checkNotNull(completed.document), report.version + 1)
            coSignings.close(completed.id, CoSigningStatus.COMPLETED, now)
        }
        // An amendment's version replaces the one signed before it (ADR-073), and any version an interim (ADR-076).
        versions.ofReport(report.id).lastOrNull { it.status == ReportVersionStatus.AUTHORISED }?.let { versions.supersede(it.id) }
        versions.insert(version, now)
        (completed?.model ?: item.model)?.let { versions.insertModel(version.id, it) }
        if (version.interim) {
            reports.signInterim(report.id, version.number, version.signedAt, report.version)
        } else {
            reports.authorise(report.id, version.signedAt, report.version)
        }
        handovers.signed(report, version)
        auditLog.record(
            AuditEntry(
                "reporting.report.authorised",
                TrackReports.ENTITY,
                report.id.value,
                Purpose.CARE,
                signingDetail(batch, version.id, evidence) +
                    listOfNotNull("interim" to version.interim, completed?.let { "coSigning" to it.id }),
            ),
        )
        // Only the tests the signed version carries: one validated since is on no signed report yet (ADR-098).
        orderItems.authorised(carried)
        events.publishEvent(ReportAuthorised(Ids.new(), TenantContext.current(), now, report.id, version.id, report.visitId))
    }

    private fun signingDetail(
        batch: SignBatch,
        version: ReportVersionId,
        evidence: SigningEvidence,
    ): Map<String, Any> =
        listOfNotNull(
            "version" to version.value,
            "batch" to batch.id,
            "certificate" to batch.certificateId,
            "helper" to evidence.helperId.value,
            "presenceRule" to evidence.presenceRule.code,
            evidence.presence?.let { "presenceAgent" to it.agentId.value },
        ).toMap()

    internal companion object {
        /** How many reports are embedded at once: each waits mostly on the time-stamping service. */
        const val PARALLEL_EMBEDDING = 8
        private const val RETENTION_KEY = "reports"
        private const val MAX_DETAIL_LENGTH = 500
        private val REPORTS = FileKind("reports")
        private val log = LoggerFactory.getLogger(CompleteSignBatch::class.java)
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
