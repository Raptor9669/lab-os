package com.labos.analytics.internal.app

import com.labos.analytics.internal.AnalyticsFeatures
import com.labos.analytics.internal.AnalyticsPermissions
import com.labos.analytics.internal.db.MisRepository
import com.labos.analytics.internal.domain.InvalidPeriod
import com.labos.analytics.internal.domain.Mis
import com.labos.analytics.internal.domain.MisPeriod
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.nowMicros
import com.labos.platform.todayInIst
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

/** A site's basic MIS over a period (ADR-086, REQ-ANLY-002). */
@Service
internal class FindMis(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val clock: Clock,
    private val mis: MisRepository,
) {
    /** The site's figures from [from] to [until], both days included, in India; its pending reports as they stand now. */
    @Transactional(readOnly = true)
    fun of(
        siteId: SiteId,
        from: LocalDate,
        until: LocalDate,
    ): Mis {
        entitlements.requireReadable(AnalyticsFeatures.MIS)
        policy.require(AnalyticsPermissions.VIEW_MIS, Purpose.QUALITY)
        val site =
            sites.find(siteId)?.takeIf { policy.allows(AnalyticsPermissions.VIEW_MIS, it.id) }
                ?: throw ResourceNotFound("site")
        val errors = MisPeriod.errors(from, until, clock.todayInIst())
        if (errors.isNotEmpty()) throw InvalidPeriod(errors)
        val period = MisPeriod(from, until)
        return Mis(
            siteId = site.id,
            siteName = site.name,
            period = period,
            registrations = mis.registrations(site.id, period),
            collections = mis.collections(site.id, period),
            pendingReports = mis.pendingReports(site.id),
            turnaround = mis.turnaround(site.id, period),
            patientTurnaround = mis.patientTurnaround(site.id, period),
            rejections = mis.rejections(site.id, period),
            criticalCalls = mis.criticalCalls(site.id, period, clock.nowMicros()),
            qcViolations = mis.qcViolations(period),
        )
    }
}
