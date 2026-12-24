package com.labos.billing.internal.app

import com.labos.billing.AdvanceId
import com.labos.billing.internal.db.AdvanceRepository
import com.labos.billing.internal.domain.Advance
import com.labos.billing.internal.domain.AdvanceNumbers
import com.labos.billing.internal.domain.Bill
import com.labos.billing.internal.domain.FinancialYear
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.domain.SeriesFull
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.Purpose
import com.labos.platform.Sites
import com.labos.platform.UserId
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * Keeps what was paid on a bill cancelled to be billed again as the patient's advance, for the bill in
 * its place (ADR-139). No money changes hands, so it counts in nobody's day. The caller holds the
 * site's and the payer's locks.
 */
@Component
internal class AdvanceMoves(
    private val advances: AdvanceRepository,
    private val sites: Sites,
    private val prefixes: SitePrefixes,
    private val auditLog: AuditLog,
) {
    /** Keeps [paid], what [bill] was paid, moved by [by] at [at]; nothing when it was paid nothing. */
    fun keep(
        bill: Bill,
        paid: Paise,
        by: UserId,
        at: Instant,
    ) {
        if (paid == Paise.ZERO) return
        val site = checkNotNull(sites.find(bill.siteId)) { "No site ${bill.siteId}" }
        val prefix = prefixes.forBilling(site)
        val year = FinancialYear.of(at.atZone(IST).toLocalDate())
        val sequence = advances.nextNumber(site.id, year)
        if (sequence > AdvanceNumbers.MAX_SEQUENCE) throw SeriesFull()
        val advance =
            Advance(
                id = AdvanceId(Ids.new()),
                siteId = site.id,
                number = AdvanceNumbers.of(prefix, year, sequence),
                financialYear = year,
                patientId = bill.patientId,
                patientNumber = bill.patientNumber,
                patientName = bill.patientName,
                method = PaymentMethod.MOVED,
                amount = paid,
                reference = null,
                receivedAt = at,
                receivedBy = by,
                fromBill = bill.id,
            )
        advances.insert(advance)
        auditLog.record(
            AuditEntry(
                "billing.advance.moved",
                "billing.advance",
                advance.id.value,
                Purpose.BILLING,
                detail = mapOf("number" to advance.number, "bill" to bill.id.value, "amountPaise" to paid.value),
            ),
        )
    }
}
