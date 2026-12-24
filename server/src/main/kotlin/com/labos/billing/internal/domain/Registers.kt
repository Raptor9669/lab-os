package com.labos.billing.internal.domain

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Paise
import com.labos.platform.UserId
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** The days a register covers, in IST, both included (ADR-137). */
internal data class RegisterPeriod(
    val from: LocalDate,
    val until: LocalDate,
) {
    val start: Instant get() = from.atStartOfDay(IST).toInstant()

    /** The moment the period is over. */
    val end: Instant get() = until.plusDays(1).atStartOfDay(IST).toInstant()

    /** Why a register can't cover it, on [today]. */
    fun problems(today: LocalDate): List<FieldError> =
        when {
            until < from -> listOf(FieldError("until", "Order"))
            until > today -> listOf(FieldError("until", "Future"))
            ChronoUnit.DAYS.between(from, until) >= MAX_DAYS -> listOf(FieldError("from", "Size"))
            else -> emptyList()
        }

    companion object {
        const val MAX_DAYS = 31
    }
}

/** The patient a register's entry names, as its bill, visit or advance recorded them. */
internal data class RegisterPatient(
    val number: String,
    val name: String,
) {
    override fun toString(): String = "RegisterPatient($number)"
}

/** One bill of the bill register. */
internal data class BillEntry(
    val billId: BillId,
    val number: String,
    val issuedAt: Instant,
    val patient: RegisterPatient,
    /** The rate card it was made on; null at the walk-in rate. */
    val rateCardName: String?,
    /** The GSTIN of whom it is made out to (ADR-153); null for anyone without one. */
    val clientGstin: String?,
    val subtotal: Paise,
    val discount: Paise,
    val total: Paise,
    /** What is due on it now, not when the period ended. */
    val due: Paise,
    /** When it was cancelled, which may be after the period; null while it stands (ADR-139). */
    val cancelledAt: Instant?,
)

/** One approved discount of the discount register. */
internal data class DiscountEntry(
    val visitNumber: String,
    /** The bill that took it; null while the visit isn't billed. */
    val billNumber: String?,
    val approvedAt: Instant,
    val subtotal: Paise,
    val percent: Int?,
    val amount: Paise,
    val reason: String,
    val requestedBy: UserId,
    val approvedBy: UserId?,
)

/** One issued refund of the refund register. */
internal data class RefundEntry(
    /** Null for a cancellation that gave nothing back. */
    val number: String?,
    val issuedAt: Instant,
    val billId: BillId?,
    val advanceId: AdvanceId?,
    /** The number of its bill or advance. */
    val of: String,
    val patient: RegisterPatient,
    val method: PaymentMethod?,
    val amount: Paise,
    val kind: RefundKind,
    val reason: String,
    val requestedBy: UserId,
    val approvedBy: UserId?,
)

/** What a movement of money was (ADR-139). */
internal enum class MoneyKind(
    val code: String,
) {
    PAYMENT("payment"),
    ADVANCE("advance"),
    REFUND("refund"),
    REVERSAL("reversal"),
    ;

    companion object {
        fun fromCode(code: String): MoneyKind = entries.first { it.code == code }
    }
}

/** One movement of money of the money register, in or out (ADR-139). */
internal data class MoneyEntry(
    val at: Instant,
    val kind: MoneyKind,
    /** The number of its bill or advance. */
    val of: String,
    val patient: RegisterPatient,
    val method: PaymentMethod,
    val reference: String?,
    /** Who paid, for part of a payer's receipt; null for the patient. */
    val payer: String?,
    /** In paise; below nothing when it went out. */
    val amount: Long,
    /** Whose day it counts in. */
    val by: UserId?,
)

/** What one payer owes by how long its bills have been due (ADR-137). */
internal data class AgeingEntry(
    /** The rate card the bills name; null for patients who pay themselves. */
    val rateCardName: String?,
    val count: Int,
    /** Due on bills issued up to 30 days ago, 31 to 60, 61 to 90, and earlier. */
    val upTo30: Paise,
    val upTo60: Paise,
    val upTo90: Paise,
    val over90: Paise,
) {
    val total: Paise get() = upTo30 + upTo60 + upTo90 + over90
}
