package com.labos.consent.internal

import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * The consent module declares no features: it is the privacy kit, which every plan includes, Comply
 * as well, because compliance is never a paid upgrade (plan §5.2). So its use cases check no
 * entitlement.
 */
@Configuration(proxyBeanMethods = false)
internal class ConsentConfiguration {
    /**
     * Who may see and publish the lab's notices (implementation guide §8.4). Every member of staff
     * may read them, since the desk shows them to patients; the lab admin publishes them. A notice
     * holds no personal data, and keeping it is one of the lab's duties under DPDP, hence the purpose.
     *
     * Whoever registers patients takes their consent too: the desk, the phlebotomist on a home
     * collection and the lab admin. They also invite patients to choose on their own phone. Every
     * member of staff who can see a patient can see what they consented to, since anything that
     * contacts or shares has to respect it.
     *
     * The staff who take consent also record a patient's withdrawal at the desk (ADR-032), and the
     * rights requests patients make to them; the lab admin works those requests (ADR-033).
     *
     * Anyone on staff reports a suspected breach, since anyone may notice one first. The lab admin
     * works the breach register, and keeps the records of processing (ADR-034).
     *
     * The lab admin and the quality manager see how many registrations have consent, and who has
     * none, to follow up (REQ-CONS-011).
     *
     * Patients answer the invitation themselves, and see and withdraw their consents on their
     * privacy page, on their own record only: the link fixes whose (ADR-031, ADR-032). No member
     * of staff holds those permissions.
     */
    @Bean
    fun consentPermissions(): PermissionSet =
        PermissionSet(
            "consent",
            listOf(
                PermissionDefinition(
                    ConsentPermissions.VIEW_NOTICE,
                    setOf(Purpose.STATUTORY),
                    StandardRole.entries.toSet(),
                    support = true,
                ),
                PermissionDefinition(ConsentPermissions.PUBLISH_NOTICE, setOf(Purpose.STATUTORY), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(
                    ConsentPermissions.CAPTURE_CONSENT,
                    setOf(Purpose.STATUTORY),
                    setOf(StandardRole.FRONT_DESK, StandardRole.PHLEBOTOMIST, StandardRole.LAB_ADMIN),
                ),
                PermissionDefinition(
                    ConsentPermissions.VIEW_CONSENT,
                    setOf(Purpose.STATUTORY),
                    StandardRole.entries.toSet(),
                    support = true,
                ),
                PermissionDefinition(
                    ConsentPermissions.OPEN_RIGHTS,
                    setOf(Purpose.STATUTORY),
                    setOf(StandardRole.FRONT_DESK, StandardRole.PHLEBOTOMIST, StandardRole.LAB_ADMIN),
                ),
                PermissionDefinition(ConsentPermissions.MANAGE_RIGHTS, setOf(Purpose.STATUTORY), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(ConsentPermissions.REPORT_BREACH, setOf(Purpose.STATUTORY), StandardRole.entries.toSet()),
                PermissionDefinition(ConsentPermissions.MANAGE_BREACHES, setOf(Purpose.STATUTORY), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(ConsentPermissions.MANAGE_PROCESSING, setOf(Purpose.STATUTORY), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(
                    ConsentPermissions.VIEW_COVERAGE,
                    setOf(Purpose.STATUTORY),
                    setOf(StandardRole.LAB_ADMIN, StandardRole.QUALITY_MANAGER),
                    support = true,
                ),
                PermissionDefinition(ConsentPermissions.ANSWER_INVITATION, setOf(Purpose.STATUTORY), emptySet(), patients = true),
                PermissionDefinition(ConsentPermissions.MANAGE_PRIVACY, setOf(Purpose.STATUTORY), emptySet(), patients = true),
            ),
        )
}

internal object ConsentPermissions {
    const val VIEW_NOTICE = "consent.notice.view"
    const val PUBLISH_NOTICE = "consent.notice.publish"
    const val CAPTURE_CONSENT = "consent.record.capture"
    const val VIEW_CONSENT = "consent.record.view"
    const val ANSWER_INVITATION = "consent.invitation.answer"
    const val MANAGE_PRIVACY = "consent.privacy.manage"
    const val OPEN_RIGHTS = "consent.rights.open"
    const val MANAGE_RIGHTS = "consent.rights.manage"
    const val REPORT_BREACH = "consent.breach.report"
    const val MANAGE_BREACHES = "consent.breach.manage"
    const val MANAGE_PROCESSING = "consent.processing.manage"
    const val VIEW_COVERAGE = "consent.coverage.view"
}
