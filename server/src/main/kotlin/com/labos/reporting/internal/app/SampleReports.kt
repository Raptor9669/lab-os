package com.labos.reporting.internal.app

import com.labos.platform.Entitlements
import com.labos.platform.Labs
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.QrCodes
import com.labos.platform.ResourceNotFound
import com.labos.platform.RulePacks
import com.labos.platform.Sites
import com.labos.platform.todayInIst
import com.labos.quality.Accreditations
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportSettingsRepository
import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.domain.SampleReport
import com.labos.reporting.internal.render.ReportRenderer
import com.labos.reporting.internal.signing.SigningProperties
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * A sample of the lab's reports as its settings have them print (REQ-REPT-044, ADR-155), so the lab admin sees
 * a change before any patient does. It has no patient: everything on it but the lab's own details is made up.
 */
@Component
internal class SampleReports(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val labs: Labs,
    private val sites: Sites,
    private val rulePacks: RulePacks,
    private val accreditations: Accreditations,
    private val settings: ReportSettingsRepository,
    private val renderer: ReportRenderer,
    private val signing: SigningProperties,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    /** The sample's PDF, as the lab's first open site would print it. It is rendered after the read's transaction ends. */
    fun pdf(): ByteArray {
        entitlements.requireReadable(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.CONFIGURE_REPORTS, Purpose.CARE)
        return renderer.pdf(checkNotNull(readOnly.execute { model() }))
    }

    private fun model(): ReportModel {
        val site = sites.all().firstOrNull { it.open } ?: throw ResourceNotFound("site")
        val verificationUrl = "${signing.verificationUrl.toString().trimEnd('/')}/r/sample"
        return SampleReport.of(
            lab = ReportModel.Lab.of(labs.current(), site, rulePacks.forSite(site.id)),
            settings = settings.current(),
            accreditation = accreditations.forReport(site.id, clock.todayInIst())?.let(ReportModel.Accreditation::of),
            verificationUrl = verificationUrl,
            qrCode = QrCodes.svgDataUri(verificationUrl),
        )
    }
}
