package com.labos.billing.internal.app

import com.labos.billing.internal.db.AdvanceRepository
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.DayCloseRepository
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
 * a UPI reference recorded once, cash within the legal limit, and none once the day is closed
 * (ADR-056). The caller holds the payer's lock from [lockPayer], so the cash counted stays true until
 * its money is recorded. A payer is a person: the record kept and those merged into it (ADR-059).
 */
@Component
internal class DeskMoney(
    private val bills: BillRepository,
    private val advances: AdvanceRepository,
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
     * The UPI reference [raw] in capitals, for [method], and why it can't be taken at the field
     * `reference`: null when it can.
     */
    fun reference(
        method: PaymentMethod,
        raw: String?,
    ): Pair<String?, String?> {
        val reference = raw?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        val problem =
            when {
                method != PaymentMethod.UPI -> if (reference == null) null else "NotAllowed"
                reference == null -> "Required"
                !UPI_REFERENCE.matches(reference) -> "Format"
                bills.isRecorded(reference) || advances.isRecorded(reference) -> "Used"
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
        val fromPatient = bills.cashFrom(payer.all, from, until) + advances.cashFrom(payer.all, from, until)
        val limit = properties.cashLimit
        if (inTransaction + amount >= limit || fromPatient + amount >= limit) throw CashLimitReached()
    }

    private companion object {
        /** What UPI apps show as the payment's reference, as the desk copies it (ADR-040). */
        val UPI_REFERENCE = Regex("^[A-Z0-9]{6,35}$")
    }
}
