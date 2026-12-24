package com.labos.billing.internal.app

import com.labos.billing.BillId
import com.labos.billing.events.BillIssued
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.DiscountRepository
import com.labos.billing.internal.db.DueRepository
import com.labos.billing.internal.db.RefundRepository
import com.labos.billing.internal.domain.Bill
import com.labos.billing.internal.domain.BillDiscount
import com.labos.billing.internal.domain.BillLine
import com.labos.billing.internal.domain.BillNumbers
import com.labos.billing.internal.domain.BillPackage
import com.labos.billing.internal.domain.BillRateCard
import com.labos.billing.internal.domain.Discount
import com.labos.billing.internal.domain.DiscountOutdated
import com.labos.billing.internal.domain.DiscountPending
import com.labos.billing.internal.domain.DiscountStatus
import com.labos.billing.internal.domain.FinancialYear
import com.labos.billing.internal.domain.NumberedBill
import com.labos.billing.internal.domain.SeriesFull
import com.labos.billing.internal.domain.VisitAlreadyBilled
import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.Sites
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.pricing.Pricing
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Issues a visit's Bill of Supply (REQ-BILL-001, REQ-BILL-006, REQ-BILL-009, ADR-040, ADR-051,
 * ADR-053): a line per item at the price the visit was made at, with the rate card it was priced on
 * and its approved discount, whom it is made out to (ADR-153), and what it says of the lab (ADR-135), under the site's next bill number of
 * the financial year in IST. Once billed, a visit is billed again only for the tests added to it since (REQ-BILL-017, ADR-112).
 */
@Service
internal class IssueBill(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val visits: Visits,
    private val sites: Sites,
    private val prefixes: SitePrefixes,
    private val bills: BillRepository,
    private val discounts: DiscountRepository,
    private val refunds: RefundRepository,
    private val dues: DueRepository,
    private val suppliers: BillSuppliers,
    private val pricing: Pricing,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun issue(visitId: VisitId): Bill {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(BillingPermissions.CREATE_BILLS, Purpose.BILLING)
        // A visit at a site the staff member doesn't bill at is no visit to them.
        val visit =
            visits.find(visitId)?.takeIf { policy.allows(BillingPermissions.CREATE_BILLS, it.siteId) } ?: throw ResourceNotFound("visit")
        val site = checkNotNull(sites.find(visit.siteId)) { "No site ${visit.siteId}" }
        bills.lockSite(site.id)
        // Checked under the site's lock, so two requests for one visit can't both pass.
        val (again, earlier) =
            bills.ofVisit(visit.id).let { all ->
                refunds.toBillAgain(all.map { it.id }).let { ids ->
                    all.partition {
                        it.id in
                            ids
                    }
                }
            }
        val billing = visit.without(earlier)
        if (earlier.isNotEmpty() && billing.items.isEmpty()) throw VisitAlreadyBilled()
        // Also under the site's lock, which asking for a discount and withdrawing it take too. It was for the first bill.
        val discount = if (earlier.isEmpty()) discounts.live(visit.id)?.also { it.requireUsableFor(visit) } else null
        val prefix = prefixes.forBilling(site)
        val now = clock.nowMicros()
        val year = FinancialYear.of(now.atZone(IST).toLocalDate())
        // Refused after the number is drawn, the bill rolls back with it, leaving no gap.
        val sequence = bills.nextNumber(site.id, year)
        if (sequence > BillNumbers.MAX_SEQUENCE) throw SeriesFull()
        val bill =
            Bill(
                id = BillId(Ids.new()),
                siteId = site.id,
                number = BillNumbers.of(prefix, year, sequence),
                financialYear = year,
                visitId = visit.id,
                visitNumber = visit.number,
                patientId = visit.patientId,
                patientNumber = visit.patientNumber,
                patientName = visit.patientName,
                lines = billing.items.map { BillLine(it.line, it.testCode, it.testName, it.amount, it.packageLine) },
                packages = billing.packages.map { BillPackage(it.line, it.code, it.name, it.amount) },
                issuedAt = now,
                issuedBy = ActorContext.current().userId,
                rateCard =
                    visit.rateCard?.let {
                        BillRateCard(it.kind, it.name, it.referenceLabel, it.reference, pricing.card(it.id)?.client, it.id)
                    },
                discount = discount?.let { BillDiscount(it.id, it.amount, it.reason) },
                visitBill = again.size + earlier.size + 1,
                supplier = suppliers.of(site),
                replaces = again.lastOrNull { it.charges(billing) }?.let { NumberedBill(it.id, it.number) },
            )
        bills.insert(bill)
        dues.open(bill)
        recorded(bill)
        return bill
    }

    private fun Discount.requireUsableFor(visit: VisitSummary) {
        if (status == DiscountStatus.PENDING) throw DiscountPending()
        // A test cancelled or added since the discount was asked for changes the total it was a part of.
        if (subtotal != visit.subtotal()) throw DiscountOutdated()
    }

    /** Whether [this] charged any test of [billing], what is billed now. */
    private fun Bill.charges(billing: VisitSummary): Boolean = lines.map { it.line }.any { line -> billing.items.any { it.line == line } }

    /** This visit with only what none of its [bills] charges: a test or package is billed once, even on a bill since cancelled with it. */
    private fun VisitSummary.without(bills: List<Bill>): VisitSummary {
        val lines = bills.flatMap { it.lines }.map { it.line }.toSet()
        val packageLines = bills.flatMap { it.packages }.map { it.line }.toSet()
        return copy(items = items.filter { it.line !in lines }, packages = packages.filter { it.line !in packageLines })
    }

    private fun recorded(bill: Bill) {
        auditLog.record(
            AuditEntry(
                "billing.bill.issued",
                "billing.bill",
                bill.id.value,
                Purpose.BILLING,
                detail =
                    mapOf(
                        "number" to bill.number,
                        "visit" to bill.visitId.value,
                        "site" to bill.siteId.value,
                        "totalPaise" to bill.total.value,
                    ) + listOfNotNull(bill.discount?.let { "discountPaise" to it.amount.value }),
            ),
        )
        events.publishEvent(
            BillIssued(
                eventId = Ids.new(),
                tenantId = TenantContext.current(),
                occurredAt = bill.issuedAt,
                billId = bill.id,
                siteId = bill.siteId,
                visitId = bill.visitId,
                patientId = bill.patientId,
                total = bill.total,
            ),
        )
    }
}
