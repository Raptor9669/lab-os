package com.labos.reporting.internal.app

import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.db.ReportSettingsRepository
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.domain.LetterheadNotSet
import com.labos.reporting.internal.domain.ReportCopyUnavailable
import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.domain.ReportVersion
import com.labos.reporting.internal.domain.ReportVersionStatus
import com.labos.reporting.internal.render.PageLayout
import com.labos.reporting.internal.render.ReportRenderer
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper

/**
 * Copies of a signed version rendered from the model it was signed from, so each prints exactly what was
 * signed: one for the lab's pre-printed letterhead, without our running header and inside the margins the
 * lab gave (plan §3.8, ADR-077), and one of a version no longer in force, which says so across every page
 * (ADR-151), because the signed file itself can't be marked without breaking its signature. A copy
 * isn't signed itself: its QR code leads to the signed version's verification page. Rendering takes
 * seconds, so it holds no transaction meanwhile.
 */
@Service
internal class PrintCopies(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val reports: ReportRepository,
    private val versions: ReportVersionRepository,
    private val settings: ReportSettingsRepository,
    private val contents: ReportContents,
    private val sensitiveReports: SensitiveReports,
    private val renderer: ReportRenderer,
    private val mapper: JsonMapper,
    transactionManager: PlatformTransactionManager,
) {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    /** [versionId]'s copy for the lab's letterhead. */
    fun onLetterhead(
        id: ReportId,
        versionId: ReportVersionId,
    ): ByteArray = copy(id, versionId, SensitiveView.LETTERHEAD_COPY, ::letterhead)

    /** The marked copy of [versionId], which is replaced or voided; there is none of a version in force. */
    fun marked(
        id: ReportId,
        versionId: ReportVersionId,
    ): ByteArray =
        copy(id, versionId, SensitiveView.VERSION) { version ->
            if (version.markAcrossCopies == null) throw ResourceNotFound("report version")
            Source(version, modelOf(version), PageLayout.STANDARD)
        }

    /**
     * [versionId]'s copy for letterhead, for a use case that has checked its own permission and that
     * the version is its report's, such as printing it (ADR-082). It joins the caller's transaction,
     * and renders inside it.
     */
    fun forPrinting(versionId: ReportVersionId): ByteArray =
        render(checkNotNull(readOnly.execute { letterhead(checkNotNull(versions.find(versionId)) { "No version $versionId" }) }))

    private fun copy(
        id: ReportId,
        versionId: ReportVersionId,
        view: SensitiveView,
        sourceOf: (ReportVersion) -> Source,
    ): ByteArray {
        entitlements.requireReadable(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.VIEW, Purpose.CARE)
        val (report, sensitive, source) =
            checkNotNull(
                readOnly.execute {
                    val report =
                        reports.find(id)?.takeIf { policy.allows(ReportingPermissions.VIEW, it.siteId) } ?: throw ResourceNotFound("report")
                    val version = versions.find(versionId)?.takeIf { it.reportId == report.id } ?: throw ResourceNotFound("report version")
                    Triple(report, sensitiveReports.isSensitive(contents.of(report)), sourceOf(version))
                },
            )
        if (sensitive) sensitiveReports.viewed(report, view, versionId)
        return render(source)
    }

    /** What [version]'s copy for letterhead is rendered from: the model it was signed from, and the lab's margins. */
    private fun letterhead(version: ReportVersion): Source {
        val margins = settings.current().letterhead ?: throw LetterheadNotSet()
        return Source(version, modelOf(version), PageLayout(margins.topMm, margins.bottomMm), letterhead = true)
    }

    private fun modelOf(version: ReportVersion): String = versions.modelOf(version.id) ?: throw ReportCopyUnavailable()

    private fun render(source: Source): ByteArray =
        renderer.pdf(
            mapper
                .readValue(source.model, ReportModel::class.java)
                .copy(letterhead = source.letterhead, outOfForce = source.version.markAcrossCopies),
            source.layout,
        )

    /** What every page of a copy says across it, once the version isn't in force. */
    private val ReportVersion.markAcrossCopies: String?
        get() =
            when (status) {
                ReportVersionStatus.AUTHORISED -> null
                ReportVersionStatus.SUPERSEDED -> "REPLACED"
                ReportVersionStatus.VOIDED -> "VOID"
            }

    private data class Source(
        val version: ReportVersion,
        val model: String,
        val layout: PageLayout,
        val letterhead: Boolean = false,
    )
}
