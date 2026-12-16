package com.labos.reporting.internal.app

import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.QrCodes
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaffProfile
import com.labos.platform.StaffRegistry
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.UserId
import com.labos.platform.todayInIst
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.db.SignBatchRepository
import com.labos.reporting.internal.db.SigningCertificateRepository
import com.labos.reporting.internal.domain.CertificateRefused
import com.labos.reporting.internal.domain.FlaggedReportInBatch
import com.labos.reporting.internal.domain.InvalidSignBatch
import com.labos.reporting.internal.domain.NoSigningCertificate
import com.labos.reporting.internal.domain.ReportContent
import com.labos.reporting.internal.domain.ReportFormat
import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.domain.ReportNotReady
import com.labos.reporting.internal.domain.ReportStatus
import com.labos.reporting.internal.domain.SignBatch
import com.labos.reporting.internal.domain.SignBatchItem
import com.labos.reporting.internal.domain.SignBatchStatus
import com.labos.reporting.internal.domain.SignatoryEngine
import com.labos.reporting.internal.domain.SignatoryNotRegistered
import com.labos.reporting.internal.domain.SigningBlocked
import com.labos.reporting.internal.domain.SigningCertificate
import com.labos.reporting.internal.domain.VersionReference
import com.labos.reporting.internal.render.ReportRenderer
import com.labos.reporting.internal.signing.CertificateChecks
import com.labos.reporting.internal.signing.PadesSigner
import com.labos.reporting.internal.signing.SigningProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID
import javax.sql.DataSource

/** A batch made ready to sign: what the signatory's token signs for each report, in order. */
data class PreparedSignBatch(
    val id: UUID,
    val expiresAt: Instant,
    /** SHA-256 over every report's data to sign: the helper shows its start beside the PIN prompt. */
    val checksum: ByteArray,
    /** The certificate the batch is for, as the helper must find it on the token. */
    val certificateFingerprint: String,
    val items: List<ToSign>,
) {
    data class ToSign(
        val reportId: ReportId,
        val toBeSigned: ByteArray,
    )

    override fun toString(): String = "PreparedSignBatch($id, ${items.size} reports)"
}

/**
 * Makes a batch of reports ready for a signatory's token (implementation guide §10.4, ADR-048).
 * Every report must be one the signatory engine lets them sign now, and their registered certificate
 * must still pass its checks. A report with flagged values is signed only on its own (plan §3.5).
 * Each report is rendered as it will be signed, its signatory's block and QR code in place and its
 * signing time fixed, and the token is asked to sign what PAdES signs of it. The signing helper
 * drives it: rendering takes seconds, so it holds no transaction meanwhile.
 */
@Service
internal class PrepareSignBatch(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val registry: StaffRegistry,
    private val certificates: SigningCertificateRepository,
    private val checks: CertificateChecks,
    private val reports: ReportRepository,
    private val contents: ReportContents,
    private val renderer: ReportRenderer,
    private val signer: PadesSigner,
    private val batches: SignBatchRepository,
    private val properties: SigningProperties,
    private val auditLog: AuditLog,
    private val clock: Clock,
    @Qualifier(SignBatchLapse.TASK_BEAN) private val lapse: OneTimeTask<Void>,
    @Value("\${db-scheduler.table-name}") table: String,
    dataSource: DataSource,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }
    private val scheduler: SchedulerClient =
        SchedulerClient.Builder
            .create(TransactionAwareDataSourceProxy(dataSource), lapse)
            .tableName(table)
            .build()

    fun prepare(reportIds: List<ReportId>): PreparedSignBatch {
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.AUTHORISE, Purpose.CARE)
        checkSize(reportIds)
        val signatory = checkNotNull(ActorContext.current().userId) { "Only a person signs reports" }
        val (profile, certificate) = checkNotNull(readOnly.execute { signer(signatory) })
        // The certificate is checked afresh, as it may have been revoked or the registered name changed since it was registered.
        val checked = checks.check(certificate.chain, profile.registeredName, clock.instant())
        if (checked is CertificateChecks.Result.Refused) throw CertificateRefused(checked.problem.code)

        val chosen = checkNotNull(readOnly.execute { reportIds.map { chosen(it, profile) } })
        // Normal results may be signed in batches; flagged results need individual review (plan §3.5).
        if (chosen.size > 1 && chosen.any { (content, _) -> content.report.progress.flagged > 0 }) throw FlaggedReportInBatch()
        // A PDF's signing time is to the second, so the batch's is too.
        val signingTime = clock.instant().truncatedTo(ChronoUnit.SECONDS)
        val items =
            chosen.mapIndexed { position, (content, version) ->
                val versionId = ReportVersionId(Ids.new())
                val pdf = renderer.pdf(signedModel(content, profile, signingTime, versionId))
                SignBatchItem(
                    position = position,
                    reportId = content.report.id,
                    reportVersion = version,
                    versionId = versionId,
                    contentHash = contents.hash(content),
                    document = pdf,
                    toBeSigned = signer.prepare(pdf, certificate.chain, signingTime),
                )
            }
        val batch =
            SignBatch(
                id = Ids.new(),
                signatoryId = signatory,
                certificateId = certificate.id,
                status = SignBatchStatus.OPEN,
                signingTime = signingTime,
                expiresAt = signingTime + properties.batchLifetime,
                items = items,
                version = 1,
            )
        transactions.executeWithoutResult {
            batches.insert(batch, clock.instant())
            scheduler.scheduleIfNotExists(lapse.instance(SignBatchLapse.instanceId(TenantContext.current(), batch.id)), batch.expiresAt)
            auditLog.record(
                AuditEntry(
                    SIGN_BATCH_PREPARED,
                    ENTITY,
                    batch.id,
                    Purpose.CARE,
                    mapOf(
                        "reports" to items.size,
                        "certificate" to certificate.id,
                    ),
                ),
            )
        }
        return PreparedSignBatch(
            id = batch.id,
            expiresAt = batch.expiresAt,
            checksum = batch.checksum,
            certificateFingerprint = certificate.fingerprint,
            items = items.map { PreparedSignBatch.ToSign(it.reportId, it.toBeSigned) },
        )
    }

    private fun signer(signatory: UserId): Pair<StaffProfile, SigningCertificate> {
        val profile = registry.profile(signatory) ?: throw SignatoryNotRegistered()
        val certificate = certificates.active(signatory) ?: throw NoSigningCertificate()
        return profile to certificate
    }

    /** [id]'s content, and its row version, if the signatory may sign it today. */
    private fun chosen(
        id: ReportId,
        profile: StaffProfile,
    ): Pair<ReportContent, Int> {
        val report =
            reports.find(id)?.takeIf { policy.allows(ReportingPermissions.AUTHORISE, it.siteId) } ?: throw ResourceNotFound("report")
        if (report.status != ReportStatus.READY) throw ReportNotReady()
        val content = contents.of(report)
        if (!SignatoryEngine.check(content, profile, clock.todayInIst()).eligible) throw SigningBlocked()
        return content to report.version
    }

    private fun signedModel(
        content: ReportContent,
        profile: StaffProfile,
        signingTime: Instant,
        versionId: ReportVersionId,
    ): ReportModel {
        val registration = checkNotNull(profile.councilRegistration) { "The signatory engine requires a registration" }
        val verificationUrl = SignedVersions.verificationUrl(properties, VersionReference(TenantContext.current(), versionId))
        val signature =
            ReportModel.Signature(
                signatory = profile.registeredName,
                qualifications = profile.qualifications.map(ReportFormat::qualification).sorted().joinToString(", "),
                registration = ReportFormat.registration(registration),
                authorisedAt = ReportFormat.dateTime(signingTime),
                verificationUrl = verificationUrl,
                qrCode = "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(QrCodes.svg(verificationUrl).toByteArray()),
            )
        return ReportModel.of(content, preview = false, signature = signature)
    }

    private fun checkSize(reportIds: List<ReportId>) {
        val errors =
            buildList {
                if (reportIds.isEmpty() || reportIds.size > properties.batchSize) add(FieldError("reports", "Size"))
                if (reportIds.toSet().size != reportIds.size) add(FieldError("reports", "Duplicate"))
            }
        if (errors.isNotEmpty()) throw InvalidSignBatch(errors)
    }

    companion object {
        const val ENTITY = "reporting.sign-batch"
        const val SIGN_BATCH_PREPARED = "reporting.sign-batch.prepared"
    }
}

/** Where a signed version's verification page is, as its QR code carries it. */
internal object SignedVersions {
    fun verificationUrl(
        properties: SigningProperties,
        reference: VersionReference,
    ): String = "${properties.verificationUrl.toString().trimEnd('/')}/r/${reference.value}"
}

/** The tenant and batch a lapse task's instance ID names. */
internal object SignBatchLapse {
    const val TASK_NAME = "reporting.lapse-sign-batch"
    const val TASK_BEAN = "signBatchLapseTask"

    fun instanceId(
        tenant: TenantId,
        batch: UUID,
    ): String = "$tenant:$batch"

    fun parse(instanceId: String): Pair<TenantId, UUID> {
        val (tenant, batch) = instanceId.split(':', limit = 2)
        return TenantId(UUID.fromString(tenant)) to UUID.fromString(batch)
    }
}
