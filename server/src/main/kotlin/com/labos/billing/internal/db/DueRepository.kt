package com.labos.billing.internal.db

import com.labos.billing.BillId
import com.labos.billing.internal.db.jooq.Tables.BILL
import com.labos.billing.internal.db.jooq.Tables.BILL_DUE
import com.labos.billing.internal.domain.Bill
import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant

/** A bill with something left to pay, as dues list it (ADR-054). */
internal data class DueBill(
    val billId: BillId,
    val number: String,
    val issuedAt: Instant,
    val siteId: SiteId,
    val patientId: PatientId,
    val patientNumber: String,
    val patientName: String,
    val total: Paise,
    val due: Paise,
)

/** How many bills are due, and what is due on them all. */
internal data class DueSummary(
    val count: Int,
    val total: Paise,
)

/**
 * What is left to pay on the current lab's bills (REQ-BILL-011): a row per bill with something to pay
 * when issued, kept as it is paid, under the patient's payments lock (ADR-040).
 */
@Repository
internal class DueRepository(
    private val dsl: DSLContext,
) {
    /** Opens [bill]'s dues, when it has something to pay. */
    fun open(bill: Bill) {
        if (bill.total <= Paise.ZERO) return
        dsl
            .insertInto(BILL_DUE)
            .set(BILL_DUE.TENANT_ID, TenantContext.current().value)
            .set(BILL_DUE.BILL_ID, bill.id.value)
            .set(BILL_DUE.SITE_ID, bill.siteId.value)
            .set(BILL_DUE.PATIENT_ID, bill.patientId.value)
            .set(BILL_DUE.ISSUED_AT, bill.issuedAt.atUtc())
            .set(BILL_DUE.DUE_PAISE, bill.total.value)
            .execute()
    }

    /** Takes [paid] off what is due on [bill]; a bill paid in full keeps its row at zero. */
    fun settle(
        bill: BillId,
        paid: Paise,
    ) {
        val updated =
            dsl
                .update(BILL_DUE)
                .set(BILL_DUE.DUE_PAISE, BILL_DUE.DUE_PAISE.minus(paid.value))
                .where(BILL_DUE.BILL_ID.eq(bill.value))
                .and(BILL_DUE.DUE_PAISE.ge(paid.value))
                .execute()
        check(updated == 1) { "Bill $bill has less than $paid due" }
    }

    /** Clears what is due on [bill], when it is cancelled (ADR-055). */
    fun clear(bill: BillId) {
        dsl.update(BILL_DUE).set(BILL_DUE.DUE_PAISE, 0L).where(BILL_DUE.BILL_ID.eq(bill.value)).execute()
    }

    /** What is still due on [visit]'s bill; zero when it is paid, or cancelled, or the visit has no bill. */
    fun dueOn(visit: VisitId): Paise =
        dsl
            .select(BILL_DUE.DUE_PAISE)
            .from(BILL_DUE)
            .join(BILL)
            .on(BILL.TENANT_ID.eq(BILL_DUE.TENANT_ID), BILL.ID.eq(BILL_DUE.BILL_ID))
            .where(BILL.VISIT_ID.eq(visit.value))
            .fetchOne(BILL_DUE.DUE_PAISE)
            ?.let(::Paise) ?: Paise.ZERO

    /** The oldest of the bills due at [sites] and, when given, for [patients]; at most [limit]. */
    fun oldest(
        sites: Collection<SiteId>,
        patients: Collection<PatientId>?,
        limit: Int,
    ): List<DueBill> =
        dsl
            .select(
                BILL.ID,
                BILL.NUMBER,
                BILL.ISSUED_AT,
                BILL.SITE_ID,
                BILL.PATIENT_ID,
                BILL.PATIENT_NUMBER,
                BILL.PATIENT_NAME,
                BILL.TOTAL_PAISE,
                BILL_DUE.DUE_PAISE,
            ).from(BILL_DUE)
            .join(BILL)
            .on(BILL.ID.eq(BILL_DUE.BILL_ID))
            .where(of(sites, patients))
            .orderBy(BILL_DUE.ISSUED_AT, BILL_DUE.BILL_ID)
            .limit(limit)
            .fetch { record ->
                DueBill(
                    billId = BillId(record[BILL.ID]),
                    number = record[BILL.NUMBER],
                    issuedAt = record[BILL.ISSUED_AT].toInstant(),
                    siteId = SiteId(record[BILL.SITE_ID]),
                    patientId = PatientId(record[BILL.PATIENT_ID]),
                    patientNumber = record[BILL.PATIENT_NUMBER],
                    patientName = record[BILL.PATIENT_NAME],
                    total = Paise(record[BILL.TOTAL_PAISE]),
                    due = Paise(record[BILL_DUE.DUE_PAISE]),
                )
            }

    /** How many bills are due at [sites] and, when given, for [patients], and what is due on them all. */
    fun summary(
        sites: Collection<SiteId>,
        patients: Collection<PatientId>?,
    ): DueSummary {
        val (count, total) =
            dsl
                .select(DSL.count(), DSL.sum(BILL_DUE.DUE_PAISE))
                .from(BILL_DUE)
                .where(of(sites, patients))
                .fetchSingle()
        return DueSummary(count, Paise(total?.longValueExact() ?: 0L))
    }

    private fun of(
        sites: Collection<SiteId>,
        patients: Collection<PatientId>?,
    ): Condition {
        val atSites = BILL_DUE.DUE_PAISE.gt(0L).and(BILL_DUE.SITE_ID.`in`(sites.map { it.value }))
        return if (patients == null) atSites else atSites.and(BILL_DUE.PATIENT_ID.`in`(patients.map { it.value }))
    }
}
