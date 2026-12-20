package com.labos.reporting.internal.app

import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.Sites
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.DeliveryRepository
import com.labos.reporting.internal.db.UnsentVersion
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** A report whose signed version no one was sent, with the visit it is for. */
internal data class UnsentVersionRow(
    val unsent: UnsentVersion,
    val visit: VisitSummary,
)

/**
 * The reports whose amended or final version went to no one who had the version it replaced
 * (REQ-REPT-030). Such a version goes on its own (ADR-073, ADR-076) unless its bill is due, a test
 * of it is sensitive, or no one who had the earlier one can be sent it now; the desk then sends it,
 * and this is where it finds which.
 */
@Service
internal class FindUnsentVersions(
    private val policy: Policy,
    private val sites: Sites,
    private val visits: Visits,
    private val deliveries: DeliveryRepository,
) {
    /** Those at the sites the staff member sends reports at, the longest signed first. */
    @Transactional(readOnly = true)
    fun list(): List<UnsentVersionRow> {
        policy.require(ReportingPermissions.DELIVER, Purpose.CARE)
        val seen = sites.all().map { it.id }.filter { policy.allows(ReportingPermissions.DELIVER, it) }
        if (seen.isEmpty()) return emptyList()
        val found = deliveries.unsentVersions(seen, LIST_SIZE)
        val byId = visits.find(found.map { it.visitId }.toSet())
        return found.map { UnsentVersionRow(it, checkNotNull(byId[it.visitId]) { "A report's visit is the lab's" }) }
    }

    private companion object {
        const val LIST_SIZE = 200
    }
}
