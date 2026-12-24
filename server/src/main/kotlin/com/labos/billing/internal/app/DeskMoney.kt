package com.labos.billing.internal.app

import com.labos.billing.internal.db.AdvanceRepository
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.DayCloseRepository
import com.labos.billing.internal.db.PayerReceiptRepository
import com.labos.billing.internal.db.PaymentRepository
import com.labos.billing.internal.domain.CashLimitReached
import com.labos.billing.internal.domain.DayClosed
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.identity.PatientId
import com.labos.identity.PatientRecords
import com.labos.identity.Patients
import com.labos.platform.IST
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.UserId
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.Locale

/**
 * The rules money taken at the desk shares, as a bill's payment or as an advance (ADR-040, ADR-054):
 * a UPI, card or bank reference recorded once, cash within the legal limit, and none once the day is closed
 * (ADR-056). The caller holds the payer's lock from [lockPayer], so the cash counted stays true until
 * its money is recorded. A payer is a person: the record kept and those merged into it (ADR-059).
 */
@Component
internal class DeskMoney(
    private val bills: BillRepository,
    private val paymentRecords: PaymentRepository,
    private val advances: AdvanceRepository,
    private val receipts: PayerReceiptRepository,
    private val closes: DayCloseRepository,
    private val properties: BillingProperties,
    private val patients: Patients,
) {
    /**
     * Holds the payments of the person [patient] is until the transaction ends, under the record
     * kept, and returns their records: what they owe, what is left of their advances and the cash
     * they paid stay true until then.
     */
    fun lockPayer(patient: PatientId): PatientRecords {
        val payer = patients.records(patient) ?: PatientRecords(patient)
        bills.lockPayer(payer.kept)
        return payer
    }

    /** Holds the payments of the people [patients] are, each once and in one order, so two receipts never wait on each other. */
    fun lockPayers(patients: Collection<PatientId>) {
        patients
            .distinct()
            .map { this.patients.records(it)?.kept ?: it }
            .distinct()
            .sortedBy { it.value }
            .forEach(bills::lockPayer)
    }

    /** Whether money with this UPI, card or bank reference is recorded already: a payment, an advance or a payer's transfer. */
    fun isRecorded(reference: String): Boolean =
        paymentRecords.isRecorded(reference) || advances.isRecorded(reference) || receipts.isRecorded(reference)

    /**
     * Refuses money [user] would take or give back at [site] at [at] once they have closed that day
     * there (ADR-056). It holds their till until the transaction ends, so their close waits for it.
     */
    fun checkDayOpen(
        site: SiteId,
        user: UserId?,
        at: Instant,
    ) {
        if (user == null) return
        val date = at.atZone(IST).toLocalDate()
        bills.lockTill(site, user, date)
        if (closes.find(site, user, date) != null) throw DayClosed()
    }

    /**
     * The reference [raw] in capitals, for [method], and why it can't be taken at the field
     * `reference`: null when it can.
     */
    fun reference(
        method: PaymentMethod,
        raw: String?,
    ): Pair<String?, String?> {
        val reference = raw?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        val format = method.deskReference
        val problem =
            when {
                format == null -> if (reference == null) null else "NotAllowed"
                reference == null -> "Required"
                !format.matches(reference) -> "Format"
                isRecorded(reference) -> "Used"
                else -> null
            }
        return reference to problem
    }

    /**
     * Refuses cash [amount] that would bring the cash of its transaction, [inTransaction] before it,
     * or the cash from [payer] on the day in IST, from any of their records, to the limit (plan §4.5).
     */
    fun checkCashLimit(
        payer: PatientRecords,
        inTransaction: Paise,
        amount: Paise,
        now: Instant,
    ) {
        val day = now.atZone(IST).toLocalDate()
        val from = day.atStartOfDay(IST).toInstant()
        val until = day.plusDays(1).atStartOfDay(IST).toInstant()
        val fromPatient = paymentRecords.cashFrom(payer.all, from, until) + advances.cashFrom(payer.all, from, until)
        val limit = properties.cashLimit
        if (inTransaction + amount >= limit || fromPatient + amount >= limit) throw CashLimitReached()
    }
}
