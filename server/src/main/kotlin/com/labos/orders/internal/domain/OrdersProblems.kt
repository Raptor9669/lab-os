package com.labos.orders.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

/** A visit that can't be made as asked, each reason at the field it concerns. */
internal class InvalidVisit(
    errors: List<FieldError>,
) : InvalidInput("ORDERS_VISIT_INVALID", "The visit can't be made as asked", errors)

/** A closed site takes no new visits. */
internal class SiteClosed : BusinessRuleViolation("ORDERS_SITE_CLOSED", "The site is closed")
