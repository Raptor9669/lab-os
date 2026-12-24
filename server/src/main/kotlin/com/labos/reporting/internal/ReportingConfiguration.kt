package com.labos.reporting.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.FeatureDefinition
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import com.labos.reporting.internal.render.RendererEndpoint
import com.labos.reporting.internal.render.RendererProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration(proxyBeanMethods = false)
internal class ReportingConfiguration {
    /**
     * Who sees reports (implementation guide §8.4, ADR-046): the signatories who will sign them, the
     * bench whose results they carry, and the lab admin, who gives the details reports print. Only
     * signatories authorise them, and only those the signatory engine finds them eligible for (ADR-047);
     * only signatories reopen a signed report to amend it (ADR-073); those who validate or sign send
     * a test back to the bench before signing (ADR-101). The results of a report with a
     * sensitive test are seen only by the signatories and the bench, who work with them (ADR-079).
     * The desk, signatories and the lab admin send signed reports to patients, as links; the lab admin
     * sets how, and how reports print (ADR-075); and a patient opens their own report from its link (ADR-050).
     */
    @Bean
    fun reportingPermissions(): PermissionSet =
        PermissionSet(
            "reporting",
            listOf(
                PermissionDefinition(
                    ReportingPermissions.VIEW,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.SIGNATORY, StandardRole.TECHNOLOGIST, StandardRole.LAB_ADMIN),
                    support = true,
                ),
                PermissionDefinition(
                    ReportingPermissions.VIEW_SENSITIVE,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.SIGNATORY, StandardRole.TECHNOLOGIST),
                ),
                PermissionDefinition(ReportingPermissions.AUTHORISE, setOf(Purpose.CARE), setOf(StandardRole.SIGNATORY)),
                PermissionDefinition(ReportingPermissions.AMEND, setOf(Purpose.CARE), setOf(StandardRole.SIGNATORY)),
                PermissionDefinition(
                    ReportingPermissions.RETURN_TESTS,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.SIGNATORY, StandardRole.TECHNOLOGIST),
                ),
                PermissionDefinition(
                    ReportingPermissions.DELIVER,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.FRONT_DESK, StandardRole.SIGNATORY, StandardRole.LAB_ADMIN),
                ),
                PermissionDefinition(ReportingPermissions.CONFIGURE_DELIVERY, setOf(Purpose.CARE), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(ReportingPermissions.CONFIGURE_REPORTS, setOf(Purpose.CARE), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(ReportingPermissions.DRAW_EVIDENCE, setOf(Purpose.STATUTORY), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(ReportingPermissions.OPEN_LINK, setOf(Purpose.CARE), emptySet(), patients = true),
            ),
        )

    /** What plans include of reporting: every LIS plan includes [ReportingFeatures.REPORTS]. */
    @Bean
    fun reportingEntitlements(): EntitlementSet =
        EntitlementSet(
            "reporting",
            features =
                listOf(
                    FeatureDefinition(ReportingFeatures.REPORTS, "Reports: drafts, previews and, from signing, the reports themselves"),
                ),
        )

    /** The renderer configured for the deployment. Tests put their own first, started when one renders. */
    @Bean
    fun rendererEndpoint(properties: RendererProperties): RendererEndpoint = RendererEndpoint { properties.url }
}

/** The reporting module's features. Every LIS plan includes [REPORTS]; Comply doesn't. */
internal object ReportingFeatures {
    const val REPORTS = "reporting.reports"
}

internal object ReportingPermissions {
    const val VIEW = "reporting.report.view"
    const val VIEW_SENSITIVE = "reporting.report.view-sensitive"
    const val AUTHORISE = "reporting.report.authorise"
    const val AMEND = "reporting.report.amend"
    const val RETURN_TESTS = "reporting.report.return-tests"
    const val DELIVER = "reporting.report.deliver"
    const val CONFIGURE_DELIVERY = "reporting.delivery.configure"
    const val CONFIGURE_REPORTS = "reporting.report.configure"
    const val DRAW_EVIDENCE = "reporting.report.draw-evidence"
    const val OPEN_LINK = "reporting.report-link.open"
}
