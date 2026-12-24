package com.labos.billing.internal.domain

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
import com.labos.identity.PatientId
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.UserId
import java.time.Instant

/** Money a patient paid at a site before a bill, by cash, UPI, card or bank transfer (ADR-054, ADR-120); it never changes. */
internal data class Advance(
    val id: AdvanceId,
    val siteId: SiteId,
    val number: String,
    val financialYear: FinancialYear,
    /** The patient as their record had them. */
    val patientId: PatientId,
    val patientNumber: String,
    val patientName: String,
    val method: PaymentMethod,
    val amount: Paise,
    /** The UPI, card or bank reference, in capitals; null for cash. */
    val reference: String?,
    val receivedAt: Instant,
    val receivedBy: UserId?,
    /** The cancelled bill its money was paid on, for one [PaymentMethod.MOVED] from it (ADR-139). */
    val fromBill: BillId? = null,
) {
    init {
        require(method != PaymentMethod.ADVANCE) { "An advance is money" }
        require(fromBill == null || method == PaymentMethod.MOVED) { "Only money moved from a bill names it" }
    }

    override fun toString(): String = "Advance($number)"
}

/** An advance as the desk enters it. */
internal data class AdvanceForm(
    val patientId: PatientId,
    val siteId: SiteId,
    val method: PaymentMethod,
    val amount: Paise,
    val reference: String?,
)

/** Receipt numbers of advances per site per financial year: `GGN1/2627/A00042` (CGST Rule 50, ADR-054). */
internal object AdvanceNumbers {
    /** The most advances a site takes in a financial year: five digits keep a number within 16 characters. */
    const val MAX_SEQUENCE = 99_999

    private const val DIGITS = 5

    fun of(
        prefix: BillPrefix,
        year: FinancialYear,
        sequence: Int,
    ): String {
        require(sequence in 1..MAX_SEQUENCE) { "Advance $sequence of a year is out of range" }
        return "$prefix/${year.code}/A${sequence.toString().padStart(DIGITS, '0')}"
    }
}
