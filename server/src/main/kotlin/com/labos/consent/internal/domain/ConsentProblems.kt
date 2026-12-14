package com.labos.consent.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

/** The lab's details for a notice are blank, too long or malformed; [fieldErrors] names each. */
class InvalidNoticeDetails(
    errors: List<FieldError>,
) : InvalidInput("CONSENT_NOTICE_DETAILS_INVALID", "The lab's details for the notice are invalid", errors)

/** A newer version of the template is approved, so a lab publishes from that one (REQ-CONS-002). */
class NoticeTemplateSuperseded : BusinessRuleViolation(
    "CONSENT_NOTICE_TEMPLATE_SUPERSEDED",
    "A newer version of the notice template is approved",
)
