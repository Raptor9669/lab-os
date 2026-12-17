package com.labos.orders.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

/** A visit that can't be made as asked, each reason at the field it concerns. */
internal class InvalidVisit(
    errors: List<FieldError>,
) : InvalidInput("ORDERS_VISIT_INVALID", "The visit can't be made as asked", errors)

/** A file that can't be kept as a prescription: empty, too large, or of another type (ADR-058). */
internal class InvalidPrescription(
    reason: String,
) : InvalidInput("ORDERS_PRESCRIPTION_INVALID", "The file can't be attached as a prescription", listOf(FieldError("file", reason)))

/** The visit has as many prescriptions as it takes. */
internal class PrescriptionsFull : BusinessRuleViolation("ORDERS_PRESCRIPTIONS_FULL", "The visit has as many prescriptions as it takes")

/** A closed site takes no new visits. */
internal class SiteClosed : BusinessRuleViolation("ORDERS_SITE_CLOSED", "The site is closed")
