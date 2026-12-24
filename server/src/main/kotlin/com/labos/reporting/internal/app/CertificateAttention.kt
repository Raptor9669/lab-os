package com.labos.reporting.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AttentionItem
import com.labos.platform.AttentionKind
import com.labos.platform.AttentionSource
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.SigningCertificateRepository
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

/**
 * Signing certificates that end within [WARNED_FOR], since a new one takes days to buy and none means no signed
 * report (REQ-PLAT-032, ADR-150): a signatory's own to them, and every signatory's to the lab admin, who is
 * also told while nobody can sign.
 */
@Component
internal class CertificateAttention(
    private val policy: Policy,
    private val entitlements: Entitlements,
    private val certificates: SigningCertificateRepository,
    private val clock: Clock,
) : AttentionSource {
    override fun items(): List<AttentionItem> {
        if (!entitlements.includes(ReportingFeatures.REPORTS)) return emptyList()
        val ends = certificates.activeEnds()
        val soon = clock.instant() + WARNED_FOR
        return buildList {
            if (policy.allows(ReportingPermissions.AUTHORISE)) {
                val own = ends[ActorContext.current().userId]?.takeIf { it <= soon }
                add(AttentionItem(AttentionKind.OWN_CERTIFICATE_ENDING, if (own == null) 0 else 1, own))
            }
            if (policy.allows(ReportingPermissions.CONFIGURE_REPORTS)) {
                val ending = ends.values.filter { it <= soon }
                add(AttentionItem(AttentionKind.CERTIFICATE_ENDING, ending.size, ending.minOrNull()))
                add(AttentionItem(AttentionKind.SET_UP_SIGNING, if (ends.isEmpty()) 1 else 0))
            }
        }
    }

    private companion object {
        val WARNED_FOR: Duration = Duration.ofDays(30)
    }
}
