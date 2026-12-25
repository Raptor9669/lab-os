package com.labos.reporting.internal.app

import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask
import com.labos.connect.ConnectedHelper
import com.labos.connect.SignatureRequest
import com.labos.connect.SigningHelpers
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.PresenceRule
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.StaffProfile
import com.labos.platform.StaffRegistry
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.UserId
import com.labos.platform.todayInIst
import com.labos.reporting.ReportId
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.CoSigningRepository
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.db.SignBatchRepository
import com.labos.reporting.internal.db.SigningCertificateRepository
import com.labos.reporting.internal.domain.AwaitingCoSignature
import com.labos.reporting.internal.domain.CertificateRefused
import com.labos.reporting.internal.domain.CoSigning
import com.labos.reporting.internal.domain.CoSigningOutdated
import com.labos.reporting.internal.domain.CommentOutdated
import com.labos.reporting.internal.domain.FlaggedReportInBatch
import com.labos.reporting.internal.domain.InterimNotAllowed
import com.labos.reporting.internal.domain.InvalidSignBatch
import com.labos.reporting.internal.domain.NoSigningCertificate
import com.labos.reporting.internal.domain.PatientCorrectedSinceValidation
import com.labos.reporting.internal.domain.PresenceNotShown
import com.labos.reporting.internal.domain.PresenceShown
import com.labos.reporting.internal.domain.RangesCorrectedSinceValidation
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportContent
import com.labos.reporting.internal.domain.ReportNotReady
import com.labos.reporting.internal.domain.ReportStatus
import com.labos.reporting.internal.domain.SignBatch
import com.labos.reporting.internal.domain.SignBatchItem
import com.labos.reporting.internal.domain.SignBatchStatus
import com.labos.reporting.internal.domain.SignatoryEngine
import com.labos.reporting.internal.domain.SignatoryNotRegistered
import com.labos.reporting.internal.domain.SigningBlockReason
import com.labos.reporting.internal.domain.SigningBlocked
import com.labos.reporting.internal.domain.SigningCertificate
import com.labos.reporting.internal.domain.SigningHelperNotConnected
import com.labos.reporting.internal.domain.VersionReference
import com.labos.reporting.internal.signing.CertificateChecks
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
import java.util.UUID
import javax.sql.DataSource

/** A batch made ready to sign and sent to the signatory's helper: what their token signs for each report, in order. */
data class PreparedSignBatch(
    val id: UUID,
    val expiresAt: Instant,
    /** The helper it went to. */
    val helper: ConnectedHelper,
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
 * Makes a batch of reports ready for a signatory's token, and sends it to their signing helper
 * (implementation guide §10.4, ADR-048, ADR-049). One of their helpers must be connected, every
 * report must be one the signatory engine lets them sign now, and their registered certificate must
 * still pass its checks. A report with flagged values is signed only on its own (plan §3.5). Where
 * a report's site's rule-pack has signatories sign only at the site, the helper must show it is
 * there (plan §11); the evidence, or its absence, is recorded either way. Each report is rendered
 * as it will be signed, its signatory's block and QR code in place and its signing time fixed, and
 * the token is asked to sign what PAdES signs of it ([SignedDocuments]). Rendering takes seconds,
 * so it holds no transaction meanwhile; the batch and its request to the helper are written in one.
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
    private val documents: SignedDocuments,
    private val batches: SignBatchRepository,
    private val coSignings: CoSigningRepository,
    private val signingHelpers: SigningHelpers,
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

    /**
     * Prepares [reportIds] for the signatory's token; as an [interim] report (ADR-076), a single
     * draft with a test validated, its other tests still to come.
     */
    fun prepare(
        reportIds: List<ReportId>,
        interim: Boolean = false,
        coSignatories: List<UserId> = emptyList(),
    ): PreparedSignBatch {
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.AUTHORISE, Purpose.CARE)
        checkSize(reportIds, interim, coSignatories)
        val signatory = checkNotNull(ActorContext.current().userId) { "Only a person signs reports" }
        val (profile, certificate) = checkNotNull(readOnly.execute { signer(signatory) })
        // The certificate is checked afresh, as it may have been revoked or the registered name changed since it was registered.
        val checked = checks.check(certificate.chain, profile.registeredName, clock.instant())
        if (checked is CertificateChecks.Result.Refused) throw CertificateRefused(checked.problem.code)

        val chosen =
            checkNotNull(
                readOnly.execute {
                    val colleagues = Colleagues(coSignatories)
                    reportIds.map { chosen(it, profile, interim, colleagues) }
                },
            )
        // Normal results may be signed in batches; flagged results need individual review (plan §3.5).
        if (chosen.size > 1 && chosen.any { it.content.report.progress.flagged > 0 }) throw FlaggedReportInBatch()
        val helper = signingHelpers.connected(signatory) ?: throw SigningHelperNotConnected()
        val presence = presenceAt(helper, chosen.map { it.content })
        // A PDF's signing time is to the second, so the batch's is too.
        val signingTime = clock.instant().truncatedTo(ChronoUnit.SECONDS)
        val items = documents.prepare(chosen, certificate, signingTime, presence)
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
                helperId = helper.id,
            )
        store(batch, profile, certificate, helper)
        return PreparedSignBatch(
            id = batch.id,
            expiresAt = batch.expiresAt,
            helper = helper,
            checksum = batch.checksum,
            certificateFingerprint = certificate.fingerprint,
            items = items.map { PreparedSignBatch.ToSign(it.reportId, it.toBeSigned) },
        )
    }

    /** Keeps [batch], schedules its lapse, and queues its request for [helper], in one transaction. */
    private fun store(
        batch: SignBatch,
        profile: StaffProfile,
        certificate: SigningCertificate,
        helper: ConnectedHelper,
    ) {
        val items = batch.items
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
                        "helper" to helper.id.value,
                        "presenceShown" to items.count { it.presence != null },
                    ),
                ),
            )
            signingHelpers.requestSignatures(
                helper.id,
                SignatureRequest(
                    batchId = batch.id,
                    signatory = profile.registeredName,
                    certificateFingerprint = certificate.fingerprint,
                    expiresAt = batch.expiresAt,
                    items = items.map { SignatureRequest.Item(it.reportId.value, it.toBeSigned) },
                ),
            )
        }
    }

    /**
     * The evidence [helper] gives of being at each of [contents]' sites. Throws [PresenceNotShown]
     * when a site's rule-pack has its reports signed only there and there is none.
     */
    private fun presenceAt(
        helper: ConnectedHelper,
        contents: List<ReportContent>,
    ): Map<SiteId, PresenceShown> {
        val sites = contents.associate { it.report.siteId to it.rules.signatories?.presenceRule }
        return buildMap {
            sites.forEach { (site, rule) ->
                val evidence = signingHelpers.presence(helper.id, site)
                if (evidence == null && rule == PresenceRule.ON_SITE) throw PresenceNotShown()
                evidence?.let { put(site, PresenceShown(it.agentId, it.address)) }
            }
        }
    }

    private fun signer(signatory: UserId): Pair<StaffProfile, SigningCertificate> {
        val profile = registry.profile(signatory) ?: throw SignatoryNotRegistered()
        val certificate = certificates.active(signatory) ?: throw NoSigningCertificate()
        return profile to certificate
    }

    /**
     * [id] as the signatory may sign it today: the next signature of a co-signing that names them
     * (ADR-106), or afresh, in full or as an [interim], with those of [colleagues] it needs.
     */
    private fun chosen(
        id: ReportId,
        profile: StaffProfile,
        interim: Boolean,
        colleagues: Colleagues,
    ): ChosenReport {
        val report =
            reports.find(id)?.takeIf { policy.allows(ReportingPermissions.AUTHORISE, it.siteId) } ?: throw ResourceNotFound("report")
        val coSigning = coSignings.openOf(id)?.takeIf { it.standsFor(report) }
        return if (coSigning == null) afresh(report, profile, interim, colleagues) else coSigned(report, coSigning, profile)
    }

    /** [report] signed from the start, in full or as an [interim], by [profile] and those of [colleagues] it needs. */
    private fun afresh(
        report: Report,
        profile: StaffProfile,
        interim: Boolean,
        colleagues: Colleagues,
    ): ChosenReport {
        when {
            interim && !report.interimSignable -> throw InterimNotAllowed()
            !interim && report.status != ReportStatus.READY -> throw ReportNotReady()
        }
        val content = contents.of(report)
        // Its last test was cancelled a moment ago, and the report is about to be.
        if (content.tests.isEmpty()) throw ReportNotReady()
        checkReadAsCorrected(content)
        val plan =
            SignatoryEngine.plan(content, profile, colleagues.at(report.siteId), clock.todayInIst(), interim) ?: throw SigningBlocked()
        return ChosenReport.Afresh(content, report.version, plan)
    }

    /**
     * Refuses [content] with a test validated against patient details (ADR-103) or ranges (ADR-145) the lab has since
     * corrected, or validated since its comment was written (ADR-157).
     */
    private fun checkReadAsCorrected(content: ReportContent) {
        val outdated = SignatoryEngine.outdated(content).map { it.reason }
        if (SigningBlockReason.PATIENT_CORRECTED in outdated) throw PatientCorrectedSinceValidation()
        if (SigningBlockReason.RANGES_CORRECTED in outdated) throw RangesCorrectedSinceValidation()
        if (SigningBlockReason.COMMENT_OUTDATED in outdated) throw CommentOutdated()
    }

    /**
     * [report]'s [coSigning], for [profile] to sign next: they are one of those it waits for, it
     * still prints what the first signatory signed, and their standing still covers their share.
     */
    private fun coSigned(
        report: Report,
        coSigning: CoSigning,
        profile: StaffProfile,
    ): ChosenReport {
        val mine = coSigning.waitingFor(profile.userId) ?: throw AwaitingCoSignature()
        val content = contents.of(report)
        checkReadAsCorrected(content)
        when {
            !contents.hash(content).contentEquals(coSigning.contentHash) -> throw CoSigningOutdated()
            !SignatoryEngine.mayCoSign(content, profile, mine.share.departments, clock.todayInIst()) -> throw SigningBlocked()
        }
        return ChosenReport.CoSigned(content, report.version, coSigning)
    }

    /** The colleagues the signatory named to co-sign, in that order, as each site's signatories include them. */
    private inner class Colleagues(
        private val named: List<UserId>,
    ) {
        private val bySite = HashMap<SiteId, List<StaffProfile>>()

        fun at(site: SiteId): List<StaffProfile> =
            if (named.isEmpty()) {
                emptyList()
            } else {
                bySite.getOrPut(site) {
                    val signatories = registry.holding(ReportingPermissions.AUTHORISE, site).associateBy { it.userId }
                    named.mapNotNull(signatories::get)
                }
            }
    }

    private fun checkSize(
        reportIds: List<ReportId>,
        interim: Boolean,
        coSignatories: List<UserId>,
    ) {
        val errors =
            buildList {
                if (coSignatories.size > CoSigning.MAX_CO_SIGNATORIES) add(FieldError("coSignatories", "Size"))
                if (coSignatories.toSet().size != coSignatories.size) add(FieldError("coSignatories", "Duplicate"))
                if (ActorContext.current().userId in coSignatories) add(FieldError("coSignatories", "Self"))
                if (reportIds.isEmpty() || reportIds.size > properties.batchSize) add(FieldError("reports", "Size"))
                // An interim report is reviewed on its own: some of its tests are still to come.
                if (interim && reportIds.size > 1) add(FieldError("reports", "InterimAlone"))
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
