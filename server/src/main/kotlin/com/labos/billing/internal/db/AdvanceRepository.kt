package com.labos.billing.internal.db

import com.labos.billing.AdvanceId
import com.labos.billing.internal.db.jooq.Tables.ADVANCE
import com.labos.billing.internal.db.jooq.Tables.ADVANCE_SERIES
import com.labos.billing.internal.db.jooq.Tables.PAYMENT
import com.labos.billing.internal.db.jooq.tables.records.AdvanceRecord
import com.labos.billing.internal.domain.Advance
import com.labos.billing.internal.domain.FinancialYear
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.identity.PatientId
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant

/** The current lab's advances, which are only ever added, their receipt series, and what each has paid (ADR-054). */
@Repository
internal class AdvanceRepository(
    private val dsl: DSLContext,
) {
    /**
     * The next advance of [year] at [site], from 1. It locks the site's series for the year until the
     * transaction ends, so no two advances share a number and one rolled back leaves no gap.
     */
    fun nextNumber(
        site: SiteId,
        year: FinancialYear,
    ): Int =
        dsl
            .insertInto(ADVANCE_SERIES)
            .set(ADVANCE_SERIES.TENANT_ID, TenantContext.current().value)
            .set(ADVANCE_SERIES.SITE_ID, site.value)
            .set(ADVANCE_SERIES.FINANCIAL_YEAR, year.startYear.toShort())
            .set(ADVANCE_SERIES.LAST_VALUE, 1)
            .onConflict(ADVANCE_SERIES.TENANT_ID, ADVANCE_SERIES.SITE_ID, ADVANCE_SERIES.FINANCIAL_YEAR)
            .doUpdate()
            .set(ADVANCE_SERIES.LAST_VALUE, ADVANCE_SERIES.LAST_VALUE.plus(1))
            .returning(ADVANCE_SERIES.LAST_VALUE)
            .fetchSingle()
            .lastValue

    fun insert(advance: Advance) {
        dsl
            .insertInto(ADVANCE)
            .set(ADVANCE.ID, advance.id.value)
            .set(ADVANCE.TENANT_ID, TenantContext.current().value)
            .set(ADVANCE.SITE_ID, advance.siteId.value)
            .set(ADVANCE.NUMBER, advance.number)
            .set(ADVANCE.FINANCIAL_YEAR, advance.financialYear.startYear.toShort())
            .set(ADVANCE.PATIENT_ID, advance.patientId.value)
            .set(ADVANCE.PATIENT_NUMBER, advance.patientNumber)
            .set(ADVANCE.PATIENT_NAME, advance.patientName)
            .set(ADVANCE.METHOD, advance.method.code)
            .set(ADVANCE.AMOUNT_PAISE, advance.amount.value)
            .set(ADVANCE.REFERENCE, advance.reference)
            .set(ADVANCE.RECEIVED_AT, advance.receivedAt.atUtc())
            .set(ADVANCE.RECEIVED_BY, advance.receivedBy?.value)
            .execute()
    }

    fun find(id: AdvanceId): Advance? = dsl.selectFrom(ADVANCE).where(ADVANCE.ID.eq(id.value)).fetchOne()?.let(::toAdvance)

    /** The advances of [patients], newest first. */
    fun ofPatients(patients: Collection<PatientId>): List<Advance> =
        dsl
            .selectFrom(ADVANCE)
            .where(ADVANCE.PATIENT_ID.`in`(patients.map { it.value }))
            .orderBy(ADVANCE.RECEIVED_AT.desc(), ADVANCE.ID.desc())
            .fetch(::toAdvance)

    /** What each of [advances] has paid of bills; one that has paid nothing isn't in it. */
    fun spent(advances: Collection<AdvanceId>): Map<AdvanceId, Paise> =
        if (advances.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(PAYMENT.ADVANCE_ID, DSL.sum(PAYMENT.AMOUNT_PAISE))
                .from(PAYMENT)
                .where(PAYMENT.ADVANCE_ID.`in`(advances.map { it.value }))
                .groupBy(PAYMENT.ADVANCE_ID)
                .fetch()
                .associate { (advance, spent) -> AdvanceId(advance) to Paise(spent.longValueExact()) }
        }

    /** The receipt number of each of [advances]. */
    fun numbers(advances: Collection<AdvanceId>): Map<AdvanceId, String> =
        if (advances.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(ADVANCE.ID, ADVANCE.NUMBER)
                .from(ADVANCE)
                .where(ADVANCE.ID.`in`(advances.map { it.value }))
                .fetch()
                .associate { (id, number) -> AdvanceId(id) to number }
        }

    /** The receipt number of each of [advances], with the patient as it recorded them. */
    fun vouchers(advances: Collection<AdvanceId>): Map<AdvanceId, Voucher> =
        if (advances.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(ADVANCE.ID, ADVANCE.NUMBER, ADVANCE.PATIENT_NUMBER, ADVANCE.PATIENT_NAME)
                .from(ADVANCE)
                .where(ADVANCE.ID.`in`(advances.map { it.value }))
                .fetch()
                .associate { (id, number, patientNumber, patientName) -> AdvanceId(id) to Voucher(number, patientNumber, patientName) }
        }

    /** Whether an advance with this UPI reference is already recorded. */
    fun isRecorded(reference: String): Boolean = dsl.fetchExists(ADVANCE, ADVANCE.REFERENCE.eq(reference))

    /** The cash [patients] paid in advances from [from] until [until]. */
    fun cashFrom(
        patients: Collection<PatientId>,
        from: Instant,
        until: Instant,
    ): Paise =
        Paise(
            dsl
                .select(DSL.sum(ADVANCE.AMOUNT_PAISE))
                .from(ADVANCE)
                .where(ADVANCE.PATIENT_ID.`in`(patients.map { it.value }))
                .and(ADVANCE.METHOD.eq(PaymentMethod.CASH.code))
                .and(ADVANCE.RECEIVED_AT.ge(from.atUtc()))
                .and(ADVANCE.RECEIVED_AT.lt(until.atUtc()))
                .fetchSingle()
                .value1()
                ?.longValueExact() ?: 0L,
        )

    /** Whether [site] has taken an advance, which fixes its prefix as a bill does. */
    fun hasAdvances(site: SiteId): Boolean = dsl.fetchExists(ADVANCE, ADVANCE.SITE_ID.eq(site.value))

    private fun toAdvance(record: AdvanceRecord): Advance =
        Advance(
            id = AdvanceId(record.id),
            siteId = SiteId(record.siteId),
            number = record.number,
            financialYear = FinancialYear(record.financialYear.toInt()),
            patientId = PatientId(record.patientId),
            patientNumber = record.patientNumber,
            patientName = record.patientName,
            method = PaymentMethod.fromCode(record.method),
            amount = Paise(record.amountPaise),
            reference = record.reference,
            receivedAt = record.receivedAt.toInstant(),
            receivedBy = record.receivedBy?.let(::UserId),
        )
}
