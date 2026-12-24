package com.labos.consent.internal.app

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.BreachRepository
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.db.RightsRequestRepository
import com.labos.consent.internal.domain.ObligationStatus
import com.labos.platform.AttentionItem
import com.labos.platform.AttentionKind
import com.labos.platform.AttentionSource
import com.labos.platform.Policy
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * The privacy duties with a time limit (REQ-PLAT-032, ADR-150): breaches still open, drills aside, and rights
 * requests near their limit. And, before the lab can ask anyone's consent, its first privacy notice.
 */
@Component
internal class ConsentAttention(
    private val policy: Policy,
    private val breaches: BreachRepository,
    private val breachProperties: BreachProperties,
    private val requests: RightsRequestRepository,
    private val requestProperties: RightsRequestProperties,
    private val notices: NoticeRepository,
    private val clock: Clock,
) : AttentionSource {
    override fun items(): List<AttentionItem> =
        buildList {
            if (policy.allows(ConsentPermissions.MANAGE_BREACHES)) add(openBreaches())
            if (policy.allows(ConsentPermissions.MANAGE_RIGHTS)) add(requestsDue())
            if (policy.allows(ConsentPermissions.PUBLISH_NOTICE)) {
                add(AttentionItem(AttentionKind.SET_UP_NOTICE, if (notices.anyPublished()) 0 else 1))
            }
        }

    private fun openBreaches(): AttentionItem {
        val now = clock.instant()
        val open = breaches.open().filterNot { it.drill }
        val limits =
            open
                .flatMap { it.obligations(now, breachProperties.deadlines, patientsTold = null) }
                .filter { it.status == ObligationStatus.DUE || it.status == ObligationStatus.OVERDUE }
                .mapNotNull { it.dueAt }
        return AttentionItem(AttentionKind.BREACH_OPEN, open.size, limits.minOrNull())
    }

    private fun requestsDue(): AttentionItem {
        val soon = clock.instant() + requestProperties.escalationLead
        val due = requests.open().map { it.dueAt }.filter { it <= soon }
        return AttentionItem(AttentionKind.RIGHTS_REQUEST_DUE, due.size, due.minOrNull())
    }
}
