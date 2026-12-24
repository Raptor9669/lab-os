package com.labos.billing.internal.domain

import com.labos.billing.BillId
import com.labos.platform.Paise
import com.labos.pricing.RateCardInfo
import java.time.Instant

/** What a client, the payer of a rate card's bills, owes now (REQ-BILL-031, ADR-156). */
internal data class ClientAccount(
    val card: RateCardInfo,
    val dues: AccountDues,
) {
    /** Whether it owes more than the limit the lab set for it. */
    val overLimit: Boolean get() = card.creditLimit?.let { dues.total > it } == true
}

/** The bills of one account with something due, and since when. */
internal data class AccountDues(
    val count: Int,
    val total: Paise,
    val oldestIssuedAt: Instant?,
) {
    companion object {
        val NONE = AccountDues(0, Paise.ZERO, null)
    }
}

/** What moved a client's balance (ADR-156). */
internal enum class AccountEntryKind(
    val code: String,
) {
    BILL("bill"),

    /** Money, tax deducted or an advance put on a bill. */
    PAYMENT("payment"),

    /** A payment taken off its bill, which is due again (ADR-139). */
    REVERSAL("reversal"),

    /** What is due on a bill lowered, with no money moved (ADR-139). */
    CREDIT("credit"),

    /** A bill cancelled: what was still due on it is due no more. */
    CANCELLATION("cancellation"),
    ;

    companion object {
        fun fromCode(code: String): AccountEntryKind = entries.first { it.code == code }
    }
}

/** One movement of a client's balance, always of one bill. */
internal data class AccountEntry(
    val at: Instant,
    val kind: AccountEntryKind,
    val billId: BillId,
    val billNumber: String,
    val visitNumber: String,
    val patient: RegisterPatient,
    /** What the desk noted for the card, such as an employee's number; null when it asks for nothing. */
    val cardReference: String?,
    /** How a payment was made; null for every other kind. */
    val method: PaymentMethod?,
    val reference: String?,
    /** In paise: above nothing when the client owes more by it, below when it owes less. */
    val amount: Long,
)

/**
 * A client's account over a period (REQ-BILL-031): what it owed at the start, each movement in order and what it
 * owed at the end. The movements up to now add up to what is due on its bills now.
 */
internal data class ClientStatement(
    val card: RateCardInfo,
    val supplier: BillSupplier,
    val siteName: String,
    val period: RegisterPeriod,
    val opening: Long,
    val entries: List<AccountEntry>,
) {
    val closing: Long get() = opening + entries.sumOf { it.amount }
}
