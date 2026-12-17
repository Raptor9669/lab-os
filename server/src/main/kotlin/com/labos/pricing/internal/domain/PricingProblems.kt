package com.labos.pricing.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

/** A price outside its limits, or a day it can't take effect from. */
internal class InvalidPrice(
    errors: List<FieldError>,
) : InvalidInput("PRICING_PRICE_INVALID", "The price is invalid", errors)

/** Only a test with an active version can be priced, because only it can be ordered. */
internal class TestNotOrderable : BusinessRuleViolation("PRICING_TEST_NOT_ORDERABLE", "The test has no approved version yet")

internal class PackageNotOrderable :
    BusinessRuleViolation("PRICING_PACKAGE_NOT_ORDERABLE", "The lab has no such package it can order")

/** A list of tests that can't be quoted, each named by its place in the list. */
internal class InvalidQuote(
    errors: List<FieldError>,
) : InvalidInput("PRICING_QUOTE_INVALID", "Some tests can't be quoted", errors)

/** A rate card whose settings can't be kept, each reason at its field. */
internal class InvalidRateCard(
    errors: List<FieldError>,
) : InvalidInput("PRICING_RATE_CARD_INVALID", "The rate card can't be kept as asked", errors)

/** A discount limit that can't be set as asked. */
internal class InvalidDiscountRule(
    errors: List<FieldError>,
) : InvalidInput("PRICING_DISCOUNT_RULE_INVALID", "The discount limit can't be set as asked", errors)
