package com.labos.billing.internal.db

import com.labos.billing.BillId
import com.labos.billing.DiscountId
import com.labos.billing.internal.db.jooq.Tables.BILL
import com.labos.billing.internal.db.jooq.Tables.BILL_LINE
import com.labos.billing.internal.db.jooq.Tables.BILL_PACKAGE
import com.labos.billing.internal.db.jooq.Tables.BILL_SERIES
import com.labos.billing.internal.db.jooq.Tables.REFUND
import com.labos.billing.internal.db.jooq.tables.records.BillLineRecord
import com.labos.billing.internal.db.jooq.tables.records.BillRecord
import com.labos.billing.internal.domain.Bill
import com.labos.billing.internal.domain.BillDiscount
import com.labos.billing.internal.domain.BillLine
import com.labos.billing.internal.domain.BillPackage
import com.labos.billing.internal.domain.BillRateCard
import com.labos.billing.internal.domain.BillRegistration
import com.labos.billing.internal.domain.BillSupplier
import com.labos.billing.internal.domain.BillWording
import com.labos.billing.internal.domain.FinancialYear
import com.labos.billing.internal.domain.NumberedBill
import com.labos.billing.internal.domain.RefundKind
import com.labos.billing.internal.domain.RefundStatus
import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.pricing.RateCardClient
import com.labos.pricing.RateCardId
import com.labos.pricing.RateCardKind
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.util.UUID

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

    /** Whether [visit] has a bill, but for one cancelled to be billed again (ADR-139). */
    fun isBilled(visit: VisitId): Boolean = dsl.fetchExists(BILL, BILL.VISIT_ID.eq(visit.value).and(standsForItsLines()))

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
            .set(BILL.VISIT_BILL, bill.visitBill.toShort())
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
            .set(BILL.CLIENT_NAME, bill.rateCard?.client?.legalName)
            .set(BILL.CLIENT_ADDRESS, bill.rateCard?.client?.address)
            .set(BILL.CLIENT_GSTIN, bill.rateCard?.client?.gstin)
            .set(BILL.RATE_CARD_ID, bill.rateCard?.id?.value)
            .set(BILL.REPLACES_BILL_ID, bill.replaces?.id?.value)
            .set(BILL.REPLACES_NUMBER, bill.replaces?.number)
            .set(BILL.SUPPLIER_NAME, bill.supplier?.legalName)
            .set(BILL.SUPPLIER_ADDRESS, bill.supplier?.address)
            .set(BILL.SUPPLIER_GSTIN, bill.supplier?.gstin)
            .set(BILL.SUPPLIER_REGISTRATION_LABEL, bill.supplier?.registration?.label)
            .set(BILL.SUPPLIER_REGISTRATION_NUMBER, bill.supplier?.registration?.number)
            .set(BILL.SAC_CODE, bill.supplier?.wording?.sacCode)
            .set(BILL.STATEMENT, bill.supplier?.wording?.statement)
            .execute()
        insertContents(bill, tenant)
    }

    /** Writes [bill]'s packages and lines, once the bill they belong to is there. */
    private fun insertContents(
        bill: Bill,
        tenant: UUID,
    ) {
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

    fun find(id: BillId): Bill? = all(BILL.ID.eq(id.value)).singleOrNull()

    fun find(ids: Collection<BillId>): List<Bill> = all(BILL.ID.`in`(ids.map { it.value }))

    /** The number of each of [bills], with the patient as it recorded them. */
    fun vouchers(bills: Collection<BillId>): Map<BillId, Voucher> =
        if (bills.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(BILL.ID, BILL.NUMBER, BILL.PATIENT_ID, BILL.PATIENT_NUMBER, BILL.PATIENT_NAME)
                .from(BILL)
                .where(BILL.ID.`in`(bills.map { it.value }))
                .fetch()
                .associate {
                    BillId(it[BILL.ID]) to
                        Voucher(it[BILL.NUMBER], PatientId(it[BILL.PATIENT_ID]), it[BILL.PATIENT_NUMBER], it[BILL.PATIENT_NAME])
                }
        }

    /** [visit]'s bills: its first, then any for tests added since (ADR-112). */
    fun ofVisit(visit: VisitId): List<Bill> = all(BILL.VISIT_ID.eq(visit.value))

    /** The lines of each of [visits] that a bill charges, one cancelled with its tests included, but not one to be billed again. */
    fun linesCharged(visits: Collection<VisitId>): Map<VisitId, Set<Int>> =
        dsl
            .select(BILL.VISIT_ID, BILL_LINE.LINE)
            .from(BILL)
            .join(BILL_LINE)
            .on(BILL_LINE.BILL_ID.eq(BILL.ID))
            .where(BILL.VISIT_ID.`in`(visits.map { it.value }))
            .and(standsForItsLines())
            .fetch()
            .groupBy({ VisitId(it.value1()) }, { it.value2().toInt() })
            .mapValues { (_, lines) -> lines.toSet() }

    /** That a bill wasn't cancelled to be billed again, so its tests are on no other (ADR-139). */
    private fun standsForItsLines(): Condition =
        DSL.notExists(
            dsl
                .selectOne()
                .from(REFUND)
                .where(REFUND.BILL_ID.eq(BILL.ID), REFUND.KIND.eq(RefundKind.REBILL.code), REFUND.STATUS.eq(RefundStatus.ISSUED.code)),
        )

    private fun advisoryLock(name: String) {
        dsl.select(DSL.field("pg_advisory_xact_lock(hashtextextended({0}, 0))", Any::class.java, name)).fetch()
    }

    /** The bills that meet [condition], in the order their visit got them, each with its lines and packages. */
    private fun all(condition: Condition): List<Bill> {
        val bills = dsl.selectFrom(BILL).where(condition).orderBy(BILL.VISIT_BILL).fetch()
        if (bills.isEmpty()) return emptyList()
        val ids = bills.map { it.id }
        val lines =
            dsl.selectFrom(BILL_LINE).where(BILL_LINE.BILL_ID.`in`(ids)).orderBy(BILL_LINE.LINE).fetch().groupBy({ it.billId }, ::toLine)
        val packages =
            dsl
                .selectFrom(BILL_PACKAGE)
                .where(BILL_PACKAGE.BILL_ID.`in`(ids))
                .orderBy(BILL_PACKAGE.LINE)
                .fetch()
                .groupBy({ it.billId }) { BillPackage(it.line.toInt(), it.packageCode, it.packageName, Paise(it.amountPaise)) }
        return bills.map { toBill(it, lines[it.id].orEmpty(), packages[it.id].orEmpty()) }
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
            visitBill = record.visitBill.toInt(),
            issuedAt = record.issuedAt.toInstant(),
            issuedBy = record.issuedBy?.let(::UserId),
            rateCard =
                record.rateCardName?.let { name ->
                    BillRateCard(
                        RateCardKind.fromCode(record.rateCardKind),
                        name,
                        record.rateCardReferenceLabel,
                        record.rateCardReference,
                        record.clientName?.let { RateCardClient(it, record.clientAddress, record.clientGstin) },
                        record.rateCardId?.let(::RateCardId),
                    )
                },
            discount =
                record.discountId?.let { id ->
                    BillDiscount(DiscountId(id), Paise(checkNotNull(record.discountPaise)), checkNotNull(record.discountReason))
                },
            supplier = toSupplier(record),
            replaces = record.replacesNumber?.let { NumberedBill(record.replacesBillId?.let(::BillId), it) },
        )

    private fun toSupplier(record: BillRecord): BillSupplier? =
        record.supplierName?.let { name ->
            BillSupplier(
                legalName = name,
                address = record.supplierAddress,
                gstin = record.supplierGstin,
                registration =
                    record.supplierRegistrationLabel?.let { BillRegistration(it, checkNotNull(record.supplierRegistrationNumber)) },
                wording = BillWording(record.sacCode, record.statement),
            )
        }

    private fun toLine(record: BillLineRecord): BillLine =
        BillLine(record.line.toInt(), record.testCode, record.testName, record.amountPaise?.let(::Paise), record.packageLine?.toInt())
}
