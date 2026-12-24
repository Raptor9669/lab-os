package com.labos.results.internal.app

import com.labos.platform.AttentionItem
import com.labos.platform.AttentionKind
import com.labos.platform.AttentionSource
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.results.internal.ResultsFeatures
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.db.CriticalAlertRepository
import com.labos.results.internal.domain.EscalationStep
import org.springframework.stereotype.Component

/** Until the lab names someone, a critical value nobody phones about reaches no one (REQ-PLAT-032, ADR-150). */
@Component
internal class EscalationAttention(
    private val policy: Policy,
    private val entitlements: Entitlements,
    private val alerts: CriticalAlertRepository,
) : AttentionSource {
    override fun items(): List<AttentionItem> {
        if (!policy.allows(ResultsPermissions.MANAGE_CRITICAL_POLICY) || !entitlements.includes(ResultsFeatures.RESULTS)) return emptyList()
        val named = alerts.policy().contact(EscalationStep.FIRST) != null
        return listOf(AttentionItem(AttentionKind.SET_UP_ESCALATION, if (named) 0 else 1))
    }
}
