package com.labos.billing.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

/** A visit is billed once, until cancelling and re-billing come (ADR-040). */
internal class VisitAlreadyBilled : BusinessRuleViolation("BILLING_VISIT_BILLED", "The visit already has a bill")

/** The site's code is too long to start its bill numbers, and the lab admin hasn't set a prefix. */
internal class PrefixRequired : BusinessRuleViolation("BILLING_PREFIX_REQUIRED", "The site has no bill prefix")

/** The site has issued every number of the financial year that fits in 16 characters. */
internal class SeriesFull : BusinessRuleViolation("BILLING_SERIES_FULL", "The site has no bill numbers left this financial year")

/** A payment that can't be taken as asked, each reason at the field it concerns. */
internal class InvalidPayment(
    errors: List<FieldError>,
) : InvalidInput("BILLING_PAYMENT_INVALID", "The payment can't be taken as asked", errors)

/** Cash that would reach the legal limit, for the bill or from the patient in the day (plan §4.5). */
internal class CashLimitReached : BusinessRuleViolation("BILLING_CASH_LIMIT", "The cash would reach the limit")

/** A bill prefix that can't be set as asked. */
internal class InvalidPrefix(
    errors: List<FieldError>,
) : InvalidInput("BILLING_PREFIX_INVALID", "The bill prefix can't be set as asked", errors)

/** A site's prefix is fixed by its first bill, so its bills always read the same. */
internal class PrefixFixed : BusinessRuleViolation("BILLING_PREFIX_FIXED", "The site has issued a bill, so its prefix is fixed")
