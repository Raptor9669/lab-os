package com.labos.billing.internal.app

import com.labos.billing.internal.db.AdvanceRepository
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.domain.CashLimitReached
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.identity.PatientId
import com.labos.platform.IST
import com.labos.platform.Paise
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.Locale

/**
 * The rules money taken at the desk shares, as a bill's payment or as an advance (ADR-040, ADR-054):
 * a UPI reference recorded once, and cash within the legal limit. The caller holds the patient's
 * payments lock, so the cash counted stays true until its money is recorded.
 */
@Component
internal class DeskMoney(
    private val bills: BillRepository,
    private val advances: AdvanceRepository,
    private val properties: BillingProperties,
) {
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
     * or the cash from [patient] on the day in IST, to the limit (plan §4.5).
     */
    fun checkCashLimit(
        patient: PatientId,
        inTransaction: Paise,
        amount: Paise,
        now: Instant,
    ) {
        val day = now.atZone(IST).toLocalDate()
        val from = day.atStartOfDay(IST).toInstant()
        val until = day.plusDays(1).atStartOfDay(IST).toInstant()
        val fromPatient = bills.cashFrom(patient, from, until) + advances.cashFrom(patient, from, until)
        val limit = properties.cashLimit
        if (inTransaction + amount >= limit || fromPatient + amount >= limit) throw CashLimitReached()
    }

    private companion object {
        /** What UPI apps show as the payment's reference, as the desk copies it (ADR-040). */
        val UPI_REFERENCE = Regex("^[A-Z0-9]{6,35}$")
    }
}
