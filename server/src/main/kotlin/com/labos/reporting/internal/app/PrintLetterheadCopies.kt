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
import com.labos.reporting.internal.domain.LetterheadCopyUnavailable
import com.labos.reporting.internal.domain.LetterheadNotSet
import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.render.PageLayout
import com.labos.reporting.internal.render.ReportRenderer
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper

/**
 * A signed version's copy for the lab's pre-printed letterhead (plan §3.8, ADR-077): rendered from
 * the model the version was signed from, so it prints exactly what was signed, without our running
 * header and inside the margins the lab gave. It isn't signed itself: its QR code leads to the
 * signed version's verification page. Rendering takes seconds, so it holds no transaction meanwhile.
 */
@Service
internal class PrintLetterheadCopies(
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

    fun pdf(
        id: ReportId,
        versionId: ReportVersionId,
    ): ByteArray {
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.VIEW, Purpose.CARE)
        val (report, sensitive, source) =
            checkNotNull(
                readOnly.execute {
                    val report =
                        reports.find(id)?.takeIf { policy.allows(ReportingPermissions.VIEW, it.siteId) } ?: throw ResourceNotFound("report")
                    versions.find(versionId)?.takeIf { it.reportId == report.id } ?: throw ResourceNotFound("report version")
                    Triple(report, sensitiveReports.isSensitive(contents.of(report)), sourceOf(versionId))
                },
            )
        if (sensitive) sensitiveReports.viewed(report, SensitiveView.LETTERHEAD_COPY, versionId)
        return render(source)
    }

    /**
     * [versionId]'s copy for letterhead, for a use case that has checked its own permission and that
     * the version is its report's, such as printing it (ADR-082). It joins the caller's transaction,
     * and renders inside it.
     */
    fun forPrinting(versionId: ReportVersionId): ByteArray = render(checkNotNull(readOnly.execute { sourceOf(versionId) }))

    /** What [versionId]'s copy is rendered from: the model it was signed from, and the lab's letterhead margins. */
    private fun sourceOf(versionId: ReportVersionId): Source {
        val letterhead = settings.current().letterhead ?: throw LetterheadNotSet()
        val model = versions.modelOf(versionId) ?: throw LetterheadCopyUnavailable()
        return Source(model, PageLayout(letterhead.topMm, letterhead.bottomMm))
    }

    private fun render(source: Source): ByteArray =
        renderer.pdf(mapper.readValue(source.model, ReportModel::class.java).copy(letterhead = true), source.layout)

    private data class Source(
        val model: String,
        val layout: PageLayout,
    )
}
