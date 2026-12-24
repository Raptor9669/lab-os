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
    /** The rate card the bill names, whose payer settles it; null at the walk-in rate. */
    val rateCardName: String? = null,
)

/** What is due on the bills that name one rate card. */
internal data class PayerDue(
    val rateCardName: String,
    val count: Int,
    val due: Paise,
)

/** Which bills due are meant: at [sites] and, when given, for [patients], naming [rateCard], and numbered [number]. */
internal data class DueFilter(
    val sites: Collection<SiteId>,
    val patients: Collection<PatientId>? = null,
    val rateCard: String? = null,
    val number: String? = null,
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

    /** What is due on [bill]: its total less its payments and credits, and nothing once it is paid or cancelled. */
    fun on(bill: BillId): Paise =
        dsl
            .select(BILL_DUE.DUE_PAISE)
            .from(BILL_DUE)
            .where(BILL_DUE.BILL_ID.eq(bill.value))
            .fetchOne()
            ?.let { Paise(it.value1()) } ?: Paise.ZERO

    /** Takes [paid], a payment or a credit, off what is due on [bill]; a bill paid in full keeps its row at zero. */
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

    /** Puts [amount], a payment reversed, back on what is due on [bill] (ADR-139). */
    fun raise(
        bill: BillId,
        amount: Paise,
    ) {
        val updated =
            dsl
                .update(BILL_DUE)
                .set(BILL_DUE.DUE_PAISE, BILL_DUE.DUE_PAISE.plus(amount.value))
                .where(BILL_DUE.BILL_ID.eq(bill.value))
                .execute()
        check(updated == 1) { "Bill $bill was paid, so it has dues" }
    }

    /** Clears what is due on [bill], when it is cancelled (ADR-055). */
    fun clear(bill: BillId) {
        dsl.update(BILL_DUE).set(BILL_DUE.DUE_PAISE, 0L).where(BILL_DUE.BILL_ID.eq(bill.value)).execute()
    }

    /** What is still due on all of [visit]'s bills; zero when they are paid or cancelled, or the visit has none. */
    fun dueOn(visit: VisitId): Paise =
        dsl
            .select(DSL.sum(BILL_DUE.DUE_PAISE))
            .from(BILL_DUE)
            .join(BILL)
            .on(BILL.TENANT_ID.eq(BILL_DUE.TENANT_ID), BILL.ID.eq(BILL_DUE.BILL_ID))
            .where(BILL.VISIT_ID.eq(visit.value))
            .fetchSingle()
            .value1()
            ?.let { Paise(it.longValueExact()) } ?: Paise.ZERO

    /** What is due at [sites] on the bills of each rate card, the most first. */
    fun byPayer(sites: Collection<SiteId>): List<PayerDue> {
        val due = DSL.sum(BILL_DUE.DUE_PAISE)
        return dsl
            .select(BILL.RATE_CARD_NAME, DSL.count(), due)
            .from(BILL_DUE)
            .join(BILL)
            .on(BILL.ID.eq(BILL_DUE.BILL_ID))
            .where(matches(DueFilter(sites)))
            .and(BILL.RATE_CARD_NAME.isNotNull)
            .groupBy(BILL.RATE_CARD_NAME)
            .orderBy(due.desc(), BILL.RATE_CARD_NAME)
            .fetch { PayerDue(checkNotNull(it.value1()), it.value2(), Paise(it.value3().longValueExact())) }
    }

    /** The oldest of the bills due that [filter] means, at most [limit]. */
    fun oldest(
        filter: DueFilter,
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
                BILL.RATE_CARD_NAME,
            ).from(BILL_DUE)
            .join(BILL)
            .on(BILL.ID.eq(BILL_DUE.BILL_ID))
            .where(matches(filter))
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
                    rateCardName = record[BILL.RATE_CARD_NAME],
                )
            }

    /** How many bills are due that [filter] means, and what is due on them all. */
    fun summary(filter: DueFilter): DueSummary {
        val (count, total) =
            dsl
                .select(DSL.count(), DSL.sum(BILL_DUE.DUE_PAISE))
                .from(BILL_DUE)
                .join(BILL)
                .on(BILL.ID.eq(BILL_DUE.BILL_ID))
                .where(matches(filter))
                .fetchSingle()
        return DueSummary(count, Paise(total?.longValueExact() ?: 0L))
    }

    private fun matches(filter: DueFilter): Condition =
        DSL.and(
            listOfNotNull(
                BILL_DUE.DUE_PAISE.gt(0L),
                BILL_DUE.SITE_ID.`in`(filter.sites.map { it.value }),
                filter.patients?.let { ids -> BILL_DUE.PATIENT_ID.`in`(ids.map { it.value }) },
                filter.rateCard?.let(BILL.RATE_CARD_NAME::eq),
                filter.number?.let(BILL.NUMBER::eq),
            ),
        )
}
