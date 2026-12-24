package com.labos.billing.internal.app

import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.domain.InvalidRegisterPeriod
import com.labos.billing.internal.domain.RegisterPeriod
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.todayInIst
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * The visits with tests on no bill (ADR-139), those on credit included: their payer is never asked for
 * money that isn't billed. The desk works through them before it closes the day.
 */
@Service
internal class UnbilledVisits(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val visits: Visits,
    private val bills: BillRepository,
    private val clock: Clock,
) {
    /** The visits made at [site] in [period] with tests on no bill, each with only those, oldest first. */
    @Transactional(readOnly = true)
    fun at(
        site: SiteId,
        period: RegisterPeriod,
    ): List<VisitSummary> {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(BillingPermissions.CREATE_BILLS, Purpose.BILLING)
        if (sites.find(site) == null || !policy.allows(BillingPermissions.CREATE_BILLS, site)) throw ResourceNotFound("site")
        period.problems(clock.todayInIst()).takeIf { it.isNotEmpty() }?.let { throw InvalidRegisterPeriod(it) }
        val made = visits.linesMadeBetween(site, period.start, period.end)
        if (made.isEmpty()) return emptyList()
        val charged = bills.linesCharged(made.keys)
        val unbilled = made.mapValues { (visit, lines) -> lines - charged[visit].orEmpty() }.filterValues { it.isNotEmpty() }
        return visits
            .find(unbilled.keys)
            .values
            .map { visit -> visit.with(unbilled.getValue(visit.id)) }
            .sortedBy { it.id.value }
    }

    /** This visit with only the tests on [lines], and the packages they are in. */
    private fun VisitSummary.with(lines: Set<Int>): VisitSummary {
        val tests = items.filter { it.line in lines }
        val inPackages = tests.mapNotNull { it.packageLine }.toSet()
        return copy(items = tests, packages = packages.filter { it.line in inPackages })
    }
}
