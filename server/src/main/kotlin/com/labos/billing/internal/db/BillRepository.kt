package com.labos.billing.internal.db

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
import com.labos.billing.DiscountId
import com.labos.billing.PaymentId
import com.labos.billing.internal.db.jooq.Tables.BILL
import com.labos.billing.internal.db.jooq.Tables.BILL_LINE
import com.labos.billing.internal.db.jooq.Tables.BILL_PACKAGE
import com.labos.billing.internal.db.jooq.Tables.BILL_SERIES
import com.labos.billing.internal.db.jooq.Tables.PAYMENT
import com.labos.billing.internal.db.jooq.tables.records.BillLineRecord
import com.labos.billing.internal.db.jooq.tables.records.BillRecord
import com.labos.billing.internal.db.jooq.tables.records.PaymentRecord
import com.labos.billing.internal.domain.Bill
import com.labos.billing.internal.domain.BillDiscount
import com.labos.billing.internal.domain.BillLine
import com.labos.billing.internal.domain.BillPackage
import com.labos.billing.internal.domain.BillRateCard
import com.labos.billing.internal.domain.FinancialYear
import com.labos.billing.internal.domain.Payment
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.pricing.RateCardKind
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate

/** The current lab's bills, their lines and payments, which are only ever added, and its bill series. */
@Repository
internal class BillRepository(
    private val dsl: DSLContext,
) {
    /**
     * Holds the bills of [site] still until the transaction ends: issuing them, and setting the
     * site's prefix, which its first bill fixes (ADR-040).
     */
    fun lockSite(site: SiteId) = advisoryLock("billing.site:${TenantContext.current()}:$site")

    /** Holds [patient]'s payments still until the transaction ends, so cash from them is counted whole. */
    fun lockPayer(patient: PatientId) = advisoryLock("billing.payer:${TenantContext.current()}:$patient")

    /**
     * Locks one person's till at [site] on [date]: their close of the day, and the money they take
     * there that day, wait for each other (ADR-056). Taken after the site's and the payer's locks.
     */
    fun lockTill(
        site: SiteId,
        user: UserId,
        date: LocalDate,
    ) = advisoryLock("billing.till:${TenantContext.current()}:$site:$user:$date")

    /**
     * The next bill of [year] at [site], from 1. It locks the site's series for the year until the
     * transaction ends, so no two bills share a number and one rolled back leaves no gap.
     */
    fun nextNumber(
        site: SiteId,
        year: FinancialYear,
    ): Int =
        dsl
            .insertInto(BILL_SERIES)
            .set(BILL_SERIES.TENANT_ID, TenantContext.current().value)
            .set(BILL_SERIES.SITE_ID, site.value)
            .set(BILL_SERIES.FINANCIAL_YEAR, year.startYear.toShort())
            .set(BILL_SERIES.LAST_VALUE, 1)
            .onConflict(BILL_SERIES.TENANT_ID, BILL_SERIES.SITE_ID, BILL_SERIES.FINANCIAL_YEAR)
            .doUpdate()
            .set(BILL_SERIES.LAST_VALUE, BILL_SERIES.LAST_VALUE.plus(1))
            .returning(BILL_SERIES.LAST_VALUE)
            .fetchSingle()
            .lastValue

    /** The last bill number each site gave in [year]; a site that gave none isn't in it. */
    fun lastNumbers(year: FinancialYear): Map<SiteId, Int> =
        dsl
            .select(BILL_SERIES.SITE_ID, BILL_SERIES.LAST_VALUE)
            .from(BILL_SERIES)
            .where(BILL_SERIES.FINANCIAL_YEAR.eq(year.startYear.toShort()))
            .fetch()
            .associate { (site, last) -> SiteId(site) to last }

    fun hasBills(site: SiteId): Boolean = dsl.fetchExists(BILL, BILL.SITE_ID.eq(site.value))

    fun isBilled(visit: VisitId): Boolean = dsl.fetchExists(BILL, BILL.VISIT_ID.eq(visit.value))

    fun insert(bill: Bill) {
        val tenant = TenantContext.current().value
        dsl
            .insertInto(BILL)
            .set(BILL.ID, bill.id.value)
            .set(BILL.TENANT_ID, tenant)
            .set(BILL.SITE_ID, bill.siteId.value)
            .set(BILL.NUMBER, bill.number)
            .set(BILL.FINANCIAL_YEAR, bill.financialYear.startYear.toShort())
            .set(BILL.VISIT_ID, bill.visitId.value)
            .set(BILL.VISIT_NUMBER, bill.visitNumber)
            .set(BILL.PATIENT_ID, bill.patientId.value)
            .set(BILL.PATIENT_NUMBER, bill.patientNumber)
            .set(BILL.PATIENT_NAME, bill.patientName)
            .set(BILL.SUBTOTAL_PAISE, bill.subtotal.value)
            .set(BILL.DISCOUNT_ID, bill.discount?.id?.value)
            .set(BILL.DISCOUNT_PAISE, bill.discount?.amount?.value)
            .set(BILL.DISCOUNT_REASON, bill.discount?.reason)
            .set(BILL.TOTAL_PAISE, bill.total.value)
            .set(BILL.ISSUED_AT, bill.issuedAt.atUtc())
            .set(BILL.ISSUED_BY, bill.issuedBy?.value)
            .set(BILL.RATE_CARD_KIND, bill.rateCard?.kind?.code ?: RateCardKind.WALK_IN.code)
            .set(BILL.RATE_CARD_NAME, bill.rateCard?.name)
            .set(BILL.RATE_CARD_REFERENCE_LABEL, bill.rateCard?.referenceLabel)
            .set(BILL.RATE_CARD_REFERENCE, bill.rateCard?.reference)
            .execute()
        if (bill.packages.isNotEmpty()) {
            dsl
                .batchInsert(
                    bill.packages.map { pkg ->
                        dsl.newRecord(BILL_PACKAGE).apply {
                            tenantId = tenant
                            billId = bill.id.value
                            line = pkg.line.toShort()
                            packageCode = pkg.code
                            packageName = pkg.name
                            amountPaise = pkg.amount.value
                        }
                    },
                ).execute()
        }
        dsl
            .batchInsert(
                bill.lines.map { line ->
                    dsl.newRecord(BILL_LINE).apply {
                        tenantId = tenant
                        billId = bill.id.value
                        this.line = line.line.toShort()
                        testCode = line.testCode
                        testName = line.testName
                        amountPaise = line.amount?.value
                        packageLine = line.packageLine?.toShort()
                    }
                },
            ).execute()
    }

    fun find(id: BillId): Bill? = one(BILL.ID.eq(id.value))

    /** The number of each of [bills], with the patient as it recorded them. */
    fun vouchers(bills: Collection<BillId>): Map<BillId, Voucher> =
        if (bills.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(BILL.ID, BILL.NUMBER, BILL.PATIENT_NUMBER, BILL.PATIENT_NAME)
                .from(BILL)
                .where(BILL.ID.`in`(bills.map { it.value }))
                .fetch()
                .associate { (id, number, patientNumber, patientName) -> BillId(id) to Voucher(number, patientNumber, patientName) }
        }

    fun ofVisit(visit: VisitId): Bill? = one(BILL.VISIT_ID.eq(visit.value))

    fun insert(payment: Payment) {
        dsl
            .insertInto(PAYMENT)
            .set(PAYMENT.ID, payment.id.value)
            .set(PAYMENT.TENANT_ID, TenantContext.current().value)
            .set(PAYMENT.BILL_ID, payment.billId.value)
            .set(PAYMENT.PATIENT_ID, payment.patientId.value)
            .set(PAYMENT.METHOD, payment.method.code)
            .set(PAYMENT.AMOUNT_PAISE, payment.amount.value)
            .set(PAYMENT.REFERENCE, payment.reference)
            .set(PAYMENT.RECEIVED_AT, payment.receivedAt.atUtc())
            .set(PAYMENT.RECEIVED_BY, payment.receivedBy?.value)
            .set(PAYMENT.ADVANCE_ID, payment.advanceId?.value)
            .execute()
    }

    /** Each of [bills]' payments, oldest first. */
    fun payments(bills: Collection<BillId>): Map<BillId, List<Payment>> =
        if (bills.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .selectFrom(PAYMENT)
                .where(PAYMENT.BILL_ID.`in`(bills.map { it.value }))
                .orderBy(PAYMENT.RECEIVED_AT, PAYMENT.ID)
                .fetch()
                .groupBy({ BillId(it.billId) }, ::toPayment)
        }

    /** What has been paid against [bill]. */
    fun paid(bill: BillId): Paise = sum(PAYMENT.BILL_ID.eq(bill.value))

    /** The cash taken for [bill]. */
    fun cashFor(bill: BillId): Paise = sum(PAYMENT.BILL_ID.eq(bill.value).and(PAYMENT.METHOD.eq(PaymentMethod.CASH.code)))

    /** The cash taken from [patients] from [from] until [until]. */
    fun cashFrom(
        patients: Collection<PatientId>,
        from: Instant,
        until: Instant,
    ): Paise =
        sum(
            PAYMENT.PATIENT_ID
                .`in`(patients.map { it.value })
                .and(PAYMENT.METHOD.eq(PaymentMethod.CASH.code))
                .and(PAYMENT.RECEIVED_AT.ge(from.atUtc()))
                .and(PAYMENT.RECEIVED_AT.lt(until.atUtc())),
        )

    /** Whether a payment with this UPI reference is already recorded. */
    fun isRecorded(reference: String): Boolean = dsl.fetchExists(PAYMENT, PAYMENT.REFERENCE.eq(reference))

    private fun advisoryLock(name: String) {
        dsl.select(DSL.field("pg_advisory_xact_lock(hashtextextended({0}, 0))", Any::class.java, name)).fetch()
    }

    /** The sum of the payments that meet [condition]: nothing when none do. */
    private fun sum(condition: Condition): Paise =
        Paise(
            dsl
                .select(DSL.sum(PAYMENT.AMOUNT_PAISE))
                .from(PAYMENT)
                .where(condition)
                .fetchSingle()
                .value1()
                ?.longValueExact() ?: 0L,
        )

    private fun one(condition: Condition): Bill? {
        val bill = dsl.selectFrom(BILL).where(condition).fetchOne() ?: return null
        val lines = dsl.selectFrom(BILL_LINE).where(BILL_LINE.BILL_ID.eq(bill.id)).orderBy(BILL_LINE.LINE).fetch()
        val packages = dsl.selectFrom(BILL_PACKAGE).where(BILL_PACKAGE.BILL_ID.eq(bill.id)).orderBy(BILL_PACKAGE.LINE).fetch()
        return toBill(
            bill,
            lines.map(::toLine),
            packages.map {
                BillPackage(it.line.toInt(), it.packageCode, it.packageName, Paise(it.amountPaise))
            },
        )
    }

    private fun toBill(
        record: BillRecord,
        lines: List<BillLine>,
        packages: List<BillPackage>,
    ): Bill =
        Bill(
            id = BillId(record.id),
            siteId = SiteId(record.siteId),
            number = record.number,
            financialYear = FinancialYear(record.financialYear.toInt()),
            visitId = VisitId(record.visitId),
            visitNumber = record.visitNumber,
            patientId = PatientId(record.patientId),
            patientNumber = record.patientNumber,
            patientName = record.patientName,
            lines = lines,
            packages = packages,
            issuedAt = record.issuedAt.toInstant(),
            issuedBy = record.issuedBy?.let(::UserId),
            rateCard =
                record.rateCardName?.let { name ->
                    BillRateCard(RateCardKind.fromCode(record.rateCardKind), name, record.rateCardReferenceLabel, record.rateCardReference)
                },
            discount =
                record.discountId?.let { id ->
                    BillDiscount(DiscountId(id), Paise(checkNotNull(record.discountPaise)), checkNotNull(record.discountReason))
                },
        )

    private fun toLine(record: BillLineRecord): BillLine =
        BillLine(record.line.toInt(), record.testCode, record.testName, record.amountPaise?.let(::Paise), record.packageLine?.toInt())

    private fun toPayment(record: PaymentRecord): Payment =
        Payment(
            id = PaymentId(record.id),
            billId = BillId(record.billId),
            patientId = PatientId(record.patientId),
            method = PaymentMethod.fromCode(record.method),
            amount = Paise(record.amountPaise),
            reference = record.reference,
            receivedAt = record.receivedAt.toInstant(),
            receivedBy = record.receivedBy?.let(::UserId),
            advanceId = record.advanceId?.let(::AdvanceId),
        )
}
