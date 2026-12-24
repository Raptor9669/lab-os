package com.labos.reporting.internal.app

import com.labos.connect.PresenceEvidence
import com.labos.connect.SigningHelpers
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.platform.ActorContext
import com.labos.platform.Entitlements
import com.labos.platform.FileStore
import com.labos.platform.Policy
import com.labos.platform.PresenceRule
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.Sites
import com.labos.platform.StaffProfile
import com.labos.platform.StaffRegistry
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.todayInIst
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.CoSigningRepository
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.db.ReportSettingsRepository
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.db.SigningCertificateRepository
import com.labos.reporting.internal.domain.CoSigning
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportContent
import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.domain.ReportStatus
import com.labos.reporting.internal.domain.ReportVersion
import com.labos.reporting.internal.domain.ReportVersionStatus
import com.labos.reporting.internal.domain.SignatoryEngine
import com.labos.reporting.internal.domain.SigningEligibility
import com.labos.reporting.internal.domain.VersionReference
import com.labos.reporting.internal.domain.sha256
import com.labos.reporting.internal.render.ReportRenderer
import com.labos.reporting.internal.signing.SigningProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/** A report in the queue, with the visit it is for and the co-signing under way for it, if one is. */
internal data class ReportRow(
    val report: Report,
    val visit: VisitSummary,
    val coSigning: CoSigningView? = null,
)

/** A report's co-signing as it stands (ADR-106), and whether it waits for the staff member's own signature. */
internal data class CoSigningView(
    val coSigning: CoSigning,
    val mine: Boolean,
)

/** The report queue as listed, and whether [more] reports wait beyond it. */
internal data class ReportQueue(
    val rows: List<ReportRow>,
    val more: Boolean,
)

/**
 * Whether a signatory is set up to sign now (ADR-049): a certificate registered, and a signing
 * helper connected, with whether it shows them at the report's site.
 */
internal data class SigningReadiness(
    val certificateRegistered: Boolean,
    val helper: HelperCheck?,
) {
    data class HelperCheck(
        val name: String,
        val presenceRule: PresenceRule,
        val presence: PresenceEvidence?,
    )
}

/** A report's content, with whether the staff member may sign it, when they are a signatory at its site. */
internal data class ReportView(
    val content: ReportContent,
    val signing: SigningEligibility?,
    /** Present with [signing]. */
    val readiness: SigningReadiness? = null,
    /** The versions signatories signed, the first first, with where each one's verification page is. */
    val versions: List<SignedVersion> = emptyList(),
    /** Whether the signatory may sign it now as an interim (ADR-076). */
    val interimEligible: Boolean = false,
    /** Whether a test of it is sensitive (ADR-079). */
    val sensitive: Boolean = false,
    /** Whether its results are withheld from the staff member, as a sensitive report they may not see the results of (ADR-079). */
    val restricted: Boolean = false,
    /** The co-signing under way for it, if one is (ADR-106). */
    val coSigning: CoSigningView? = null,
)

/** A signed version as staff see it. */
internal data class SignedVersion(
    val version: ReportVersion,
    val verificationUrl: String,
    /** Whether it prints a copy for the lab's pre-printed letterhead (ADR-077). */
    val letterheadCopy: Boolean = false,
    /** Whether it is no longer in force and prints a copy that says so (ADR-151). */
    val markedCopy: Boolean = false,
)

/**
 * What staff see of reports at their sites (REQ-REPT-003, REQ-REPT-004). A report's content is read
 * afresh from the visit, its results and the site each time, never from a copy, so a draft never
 * shows a detail that has since changed. Reads check permission; rendering checks the plan too.
 */
@Service
internal class FindReports(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val visits: Visits,
    private val contents: ReportContents,
    private val registry: StaffRegistry,
    private val reports: ReportRepository,
    private val versions: ReportVersionRepository,
    private val coSignings: CoSigningRepository,
    private val reportSettings: ReportSettingsRepository,
    private val certificates: SigningCertificateRepository,
    private val signingHelpers: SigningHelpers,
    private val files: FileStore,
    private val signing: SigningProperties,
    private val renderer: ReportRenderer,
    private val sensitiveReports: SensitiveReports,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    /**
     * The reports in [status] at the staff member's sites, or those ready: those of urgent visits
     * first, then the longest waiting (REQ-REPT-031). With [visitNumber], only that visit's report,
     * whatever its status, so a report beyond the queue's size is still found. With
     * [forMyCoSignature], those whose co-signing waits for the staff member (REQ-REPT-032).
     */
    @Transactional(readOnly = true)
    fun queue(
        status: ReportStatus?,
        visitNumber: String? = null,
        forMyCoSignature: Boolean = false,
    ): ReportQueue {
        policy.require(ReportingPermissions.VIEW, Purpose.CARE)
        if (visitNumber != null && !forMyCoSignature) return ReportQueue(rows(listOfNotNull(ofVisit(visitNumber))), more = false)
        val seen = sites.all().map { it.id }.filter { policy.allows(ReportingPermissions.VIEW, it) }
        if (seen.isEmpty()) return ReportQueue(emptyList(), more = false)
        // One more than is listed tells whether others wait beyond the list.
        val found =
            if (forMyCoSignature) {
                val waiting = ActorContext.current().userId?.let { coSignings.reportsWaitingFor(it, seen, QUEUE_SIZE + 1) }.orEmpty()
                val byId = reports.findAll(waiting).associateBy { it.id }
                waiting.mapNotNull(byId::get)
            } else {
                reports.withStatus(listOf(status ?: ReportStatus.READY), seen, QUEUE_SIZE + 1)
            }
        return ReportQueue(rows(found.take(QUEUE_SIZE)), more = found.size > QUEUE_SIZE)
    }

    /** The report of the visit numbered [visitNumber], if it has one at a site the staff member sees reports at. */
    private fun ofVisit(visitNumber: String): Report? {
        val visit = visits.findByNumber(visitNumber.trim().uppercase()) ?: return null
        return reports.findByVisit(visit.id)?.takeIf { policy.allows(ReportingPermissions.VIEW, it.siteId) }
    }

    /** Each of [listed] with its visit and, where one stands, its co-signing. */
    private fun rows(listed: List<Report>): List<ReportRow> {
        val byId = visits.find(listed.map { it.visitId }.toSet())
        val open = coSignings.openOf(listed.map { it.id })
        return listed.map { report ->
            ReportRow(
                report,
                checkNotNull(byId[report.visitId]) {
                    "A report's visit is the lab's"
                },
                open[report.id]?.let { standing(it, report) },
            )
        }
    }

    /** [coSigning] as the staff member sees it, if it still stands for [report]. */
    private fun standing(
        coSigning: CoSigning,
        report: Report,
    ): CoSigningView? {
        val signatory = ActorContext.current().userId?.takeIf { policy.allows(ReportingPermissions.AUTHORISE, report.siteId) }
        return coSigning.takeIf { it.standsFor(report) }?.let { CoSigningView(it, signatory != null && it.waitingFor(signatory) != null) }
    }

    /**
     * The colleagues the signatory may name to co-sign (REQ-REPT-032): the other signatories at the
     * sites they sign at whose profile the staff registry records, by name.
     */
    @Transactional(readOnly = true)
    fun coSignatories(): List<StaffProfile> {
        policy.require(ReportingPermissions.AUTHORISE, Purpose.CARE)
        val me = ActorContext.current().userId
        return sites
            .all()
            .map { it.id }
            .filter { policy.allows(ReportingPermissions.AUTHORISE, it) }
            .flatMap { registry.holding(ReportingPermissions.AUTHORISE, it) }
            .filter { it.userId != me }
            .distinctBy { it.userId }
            .sortedWith(compareBy({ it.registeredName }, { it.userId.value }))
    }

    /**
     * [id]'s content and, for a signatory at its site, what the signatory engine says of their
     * signing it today (REQ-REPT-006): read afresh, like the content, so a change to the registry,
     * the catalogue or the site shows at once.
     */
    fun details(id: ReportId): ReportView {
        val view = checkNotNull(readOnly.execute { view(id) })
        if (view.sensitive && !view.restricted) sensitiveReports.viewed(view.content.report, SensitiveView.DETAILS)
        return view
    }

    private fun view(id: ReportId): ReportView {
        val content = contents.of(seen(id))
        // A signed report is past signing: the engine has nothing to say of it.
        val signatory =
            ActorContext.current().userId?.takeIf {
                content.report.status != ReportStatus.AUTHORISED &&
                    policy.allows(ReportingPermissions.AUTHORISE, content.report.siteId)
            }
        val profile = signatory?.let(registry::profile)
        val signing = signatory?.let { SignatoryEngine.check(content, profile, clock.todayInIst()) }
        val interim =
            signatory?.takeIf { content.report.interimSignable }?.let {
                SignatoryEngine.check(content, profile, clock.todayInIst(), interim = true).eligible
            } ?: false
        val readiness = signatory?.let { readiness(it, content) }
        val found = versions.ofReport(id)
        val copied = versions.withModels(found.map { it.id })
        val letterhead = reportSettings.current().letterhead != null
        val signed =
            found.map { version ->
                SignedVersion(
                    version,
                    SignedVersions.verificationUrl(this.signing, VersionReference(TenantContext.current(), version.id)),
                    letterheadCopy = letterhead && version.id in copied,
                    markedCopy = version.status != ReportVersionStatus.AUTHORISED && version.id in copied,
                )
            }
        val sensitive = sensitiveReports.isSensitive(content)
        return ReportView(
            content,
            signing,
            readiness,
            signed,
            interim,
            sensitive = sensitive,
            restricted = sensitive && !sensitiveReports.mayView(content.report),
            coSigning = coSignings.openOf(id)?.let { standing(it, content.report) },
        )
    }

    private fun readiness(
        signatory: UserId,
        content: ReportContent,
    ): SigningReadiness {
        val helper =
            signingHelpers.connected(signatory)?.let { connected ->
                SigningReadiness.HelperCheck(
                    name = connected.name,
                    presenceRule = content.rules.signatories?.presenceRule ?: PresenceRule.RECORDED,
                    presence = signingHelpers.presence(connected.id, content.report.siteId),
                )
            }
        return SigningReadiness(certificates.active(signatory) != null, helper)
    }

    /**
     * [id]'s preview: its PDF as it stands, marked on every page as no report (REQ-REPT-005). It is
     * rendered after the read's transaction ends, so no connection waits on the renderer.
     */
    fun preview(id: ReportId): ByteArray {
        entitlements.requireReadable(ReportingFeatures.REPORTS)
        val content = checkNotNull(readOnly.execute { contents.of(seen(id)) })
        if (sensitiveReports.isSensitive(content)) sensitiveReports.viewed(content.report, SensitiveView.PREVIEW)
        return renderer.pdf(ReportModel.of(content, preview = true))
    }

    /** A signed version of [id], exactly as signed and kept (REQ-REPT-008). The file is read after the transaction ends. */
    fun versionPdf(
        id: ReportId,
        versionId: ReportVersionId,
    ): ByteArray {
        entitlements.requireReadable(ReportingFeatures.REPORTS)
        val (report, version, sensitive) =
            checkNotNull(
                readOnly.execute {
                    val report = seen(id)
                    val version = versions.find(versionId)?.takeIf { it.reportId == report.id } ?: throw ResourceNotFound("report version")
                    Triple(report, version, sensitiveReports.isSensitive(contents.of(report)))
                },
            )
        if (sensitive) sensitiveReports.viewed(report, SensitiveView.VERSION, versionId)
        val pdf = files.read(version.file)
        check(sha256(pdf).contentEquals(version.sha256)) { "Signed version $versionId no longer matches its hash" }
        return pdf
    }

    private fun seen(id: ReportId): Report {
        policy.require(ReportingPermissions.VIEW, Purpose.CARE)
        return reports.find(id)?.takeIf { policy.allows(ReportingPermissions.VIEW, it.siteId) } ?: throw ResourceNotFound("report")
    }

    private companion object {
        const val QUEUE_SIZE = 200
    }
}
