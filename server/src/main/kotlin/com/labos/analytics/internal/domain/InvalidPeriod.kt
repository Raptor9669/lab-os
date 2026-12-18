package com.labos.analytics.internal.domain

import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

/** A MIS period breaks a rule: it ends before it starts or after today, or is longer than 93 days. */
class InvalidPeriod(
    errors: List<FieldError>,
) : InvalidInput("ANALYTICS_PERIOD_INVALID", "The period isn't valid", errors)
