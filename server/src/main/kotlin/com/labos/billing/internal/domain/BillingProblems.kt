package com.labos.billing.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

/** A visit moves to another patient only once no bill in the wrong name stands (ADR-141). */
internal class VisitStillBilled :
    BusinessRuleViolation("BILLING_VISIT_STILL_BILLED", "The visit has a bill: cancel it to bill again, move the visit, then bill it")

/** A visit's rate card is corrected only once no bill at the old prices stands (ADR-153). */
internal class BillStands :
    BusinessRuleViolation("BILLING_BILL_STANDS", "The visit has a bill: cancel it to bill again, correct the rate card, then bill it")

/** Every test of the visit is on a bill already; only tests added since make another (ADR-040, ADR-112). */
internal class VisitAlreadyBilled : BusinessRuleViolation("BILLING_VISIT_BILLED", "The visit already has a bill")

/** The visit's tests changed after its discount was asked for, so it is withdrawn and asked for again (ADR-053). */
internal class DiscountOutdated :
    BusinessRuleViolation("BILLING_DISCOUNT_OUTDATED", "The visit's tests changed after its discount was given")

/** The site's code is too long to start its bill numbers, and the lab admin hasn't set a prefix. */
internal class PrefixRequired : BusinessRuleViolation("BILLING_PREFIX_REQUIRED", "The site has no bill prefix")

/** The site has issued every number of the financial year that fits in 16 characters. */
internal class SeriesFull : BusinessRuleViolation("BILLING_SERIES_FULL", "The site has no bill numbers left this financial year")

/** A payment that can't be taken as asked, each reason at the field it concerns. */
internal class InvalidPayment(
    errors: List<FieldError>,
) : InvalidInput("BILLING_PAYMENT_INVALID", "The payment can't be taken as asked", errors)

/** A bill paid with a payer's money is billed again only once that money is taken off it (ADR-139). */
internal class PaidByPayer : BusinessRuleViolation("BILLING_PAID_BY_PAYER", "A payer's receipt paid the bill, so it is reversed first")

/** Cash that would reach the legal limit, for the bill or from the patient in the day (plan §4.5). */
internal class CashLimitReached : BusinessRuleViolation("BILLING_CASH_LIMIT", "The cash would reach the limit")

/** A bill prefix that can't be set as asked. */
internal class InvalidPrefix(
    errors: List<FieldError>,
) : InvalidInput("BILLING_PREFIX_INVALID", "The bill prefix can't be set as asked", errors)

/** What a site's bills say besides can't be set as asked, each reason at its field. */
internal class InvalidBillWording(
    errors: List<FieldError>,
) : InvalidInput("BILLING_WORDING_INVALID", "What the bills say can't be set as asked", errors)

/** A site's prefix is fixed by its first bill, so its bills always read the same. */
internal class PrefixFixed : BusinessRuleViolation("BILLING_PREFIX_FIXED", "The site has issued a bill, so its prefix is fixed")

/** A discount that can't be asked for, or refused, as asked, each reason at its field. */
internal class InvalidDiscount(
    errors: List<FieldError>,
) : InvalidInput("BILLING_DISCOUNT_INVALID", "The discount can't be taken as asked", errors)

/** A visit has at most one discount waiting or approved; the desk withdraws it to ask again. */
internal class DiscountExists : BusinessRuleViolation("BILLING_DISCOUNT_EXISTS", "The visit already has a discount")

/** A visit isn't billed while its discount waits, because an issued bill never changes. */
internal class DiscountPending : BusinessRuleViolation("BILLING_DISCOUNT_PENDING", "The visit's discount waits for approval")

/** The discount was already approved, refused or withdrawn. */
internal class DiscountDecided : BusinessRuleViolation("BILLING_DISCOUNT_DECIDED", "The discount was already decided")

/** The discount is more than the approver's own limit at the visit's site. */
internal class DiscountOverLimit : BusinessRuleViolation("BILLING_DISCOUNT_OVER_LIMIT", "The discount is above your limit")

/** Nobody approves their own discount. */
internal class OwnDiscount : BusinessRuleViolation("BILLING_DISCOUNT_OWN", "You asked for this discount, so someone else approves it")

/** An advance that can't be taken as asked, each reason at the field it concerns. */
internal class InvalidAdvance(
    errors: List<FieldError>,
) : InvalidInput("BILLING_ADVANCE_INVALID", "The advance can't be taken as asked", errors)

/** A refund that can't be asked for as it is, each reason at the field it concerns. */
internal class InvalidRefund(
    errors: List<FieldError>,
) : InvalidInput("BILLING_REFUND_INVALID", "The refund can't be asked for as it is", errors)

/** The bill or advance already has a refund waiting; while a cancellation waits, the bill takes no payment. */
internal class RefundPending : BusinessRuleViolation("BILLING_REFUND_PENDING", "A refund waits for approval")

/** The refund was issued, refused or withdrawn already. */
internal class RefundDecided : BusinessRuleViolation("BILLING_REFUND_DECIDED", "The refund was already decided")

/** The approver asked for the refund themselves; someone else approves it. */
internal class OwnRefund : BusinessRuleViolation("BILLING_REFUND_OWN", "You asked for this refund, so someone else approves it")

/** The bill was cancelled, so it takes no payment and no further refund. */
internal class BillCancelled : BusinessRuleViolation("BILLING_BILL_CANCELLED", "The bill is cancelled")

/** The bill is a client's to pay, so the patient isn't told what it came to (ADR-159). */
internal class BillOfClient : BusinessRuleViolation("BILLING_BILL_OF_CLIENT", "A client pays this bill, so it isn't sent to the patient")

/** The patient has no mobile number, or agreed to bills by neither WhatsApp nor SMS (ADR-159). */
internal class PatientNotReachable :
    BusinessRuleViolation("BILLING_PATIENT_NOT_REACHABLE", "The patient has no mobile number, or hasn't agreed to bills by message")

/** Part of a bill with something due is refunded; it is cancelled instead, or paid first. */
internal class BillDue : BusinessRuleViolation("BILLING_BILL_DUE", "The bill has something due, so it is cancelled instead")

/** The unmatched payment's refund is recorded already (ADR-062). */
internal class UnmatchedPaymentRefunded :
    BusinessRuleViolation("BILLING_UNMATCHED_PAYMENT_REFUNDED", "The payment's refund is already recorded")

/** A register's days that can't be covered, each reason at its field. */
internal class InvalidRegisterPeriod(
    errors: List<FieldError>,
) : InvalidInput("BILLING_PERIOD_INVALID", "The register can't cover those days", errors)

/** A register with more entries than one answer holds; part of a register would mislead, so it is refused. */
internal class RegisterTooLong :
    BusinessRuleViolation("BILLING_REGISTER_TOO_LONG", "The register has too many entries for one page: choose fewer days")

/** A close that can't be made as asked, each reason at the field it concerns. */
internal class InvalidDayClose(
    errors: List<FieldError>,
) : InvalidInput("BILLING_DAY_CLOSE_INVALID", "The day can't be closed as asked", errors)

/** The staff member closed their day at the site, so it takes no more of their money. */
internal class DayClosed : BusinessRuleViolation("BILLING_DAY_CLOSED", "The day is closed at this site")

/** A cheque for the bill waits for the bank, so the bill takes no other payment or refund until it clears or comes back (ADR-136). */
internal class ChequeWaiting : BusinessRuleViolation("BILLING_CHEQUE_WAITING", "A cheque for the bill waits for the bank")

/** A payer's money that can't be recorded as asked, each reason at the field it concerns. */
internal class InvalidPayerReceipt(
    errors: List<FieldError>,
) : InvalidInput("BILLING_PAYER_RECEIPT_INVALID", "The payer's money can't be recorded as asked", errors)

/** The cheque was cleared or returned already, or the receipt has no cheque, or no tax, to act on. */
internal class PayerReceiptSettled :
    BusinessRuleViolation("BILLING_PAYER_RECEIPT_SETTLED", "The receipt no longer waits for this")

/** A UPI QR for the bill is waiting to be paid, so the bill takes no other payment or refund until it is paid or cancelled (ADR-062). */
internal class UpiPaymentWaiting : BusinessRuleViolation("BILLING_UPI_WAITING", "A UPI QR for the bill is waiting to be paid")

/** A UPI QR that can't be made as asked, each reason at the field it concerns. */
internal class InvalidUpiRequest(
    errors: List<FieldError>,
) : InvalidInput("BILLING_UPI_REQUEST_INVALID", "The UPI QR can't be made as asked", errors)

/** The UPI QR was paid, cancelled or expired already, so it can't be cancelled. */
internal class UpiRequestClosed : BusinessRuleViolation("BILLING_UPI_REQUEST_CLOSED", "The UPI QR is no longer waiting")
