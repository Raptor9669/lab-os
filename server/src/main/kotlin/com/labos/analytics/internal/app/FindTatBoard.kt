package com.labos.analytics.internal.app

import com.labos.analytics.internal.AnalyticsFeatures
import com.labos.analytics.internal.AnalyticsPermissions
import com.labos.analytics.internal.db.TatBoardRepository
import com.labos.analytics.internal.domain.TatBoard
import com.labos.analytics.internal.domain.TatRules
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A site's TAT board (ADR-086, REQ-ANLY-001). */
@Service
internal class FindTatBoard(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val clock: Clock,
    private val tests: TatBoardRepository,
) {
    /** The site's tests not yet authorised, the first due first, as they stand now. */
    @Transactional(readOnly = true)
    fun of(siteId: SiteId): TatBoard {
        entitlements.requireReadable(AnalyticsFeatures.TAT)
        policy.require(AnalyticsPermissions.VIEW_TAT, Purpose.CARE)
        val site =
            sites.find(siteId)?.takeIf { policy.allows(AnalyticsPermissions.VIEW_TAT, it.id) }
                ?: throw ResourceNotFound("site")
        val now = clock.nowMicros()
        val open = tests.open(site.id, now, TatRules.BOARD_SIZE)
        return TatBoard(site.id, site.name, now, open.total, open.breached, open.items)
    }
}
