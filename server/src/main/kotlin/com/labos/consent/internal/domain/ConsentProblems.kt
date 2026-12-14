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

/** The lab hasn't published its patient notice, so there is nothing to consent to yet. */
class NoticeNotPublished : BusinessRuleViolation("CONSENT_NOTICE_NOT_PUBLISHED", "The lab hasn't published its privacy notice")

/** The patient was shown a notice version that a newer one has replaced; show them the latest (REQ-CONS-003). */
class NoticeVersionSuperseded : BusinessRuleViolation(
    "CONSENT_NOTICE_VERSION_SUPERSEDED",
    "A newer version of the privacy notice is published",
)

/** The number isn't on the patient's record: a code goes only to one that is (REQ-CONS-003). */
class MobileNotOnRecord : BusinessRuleViolation("CONSENT_MOBILE_NOT_ON_RECORD", "This mobile number isn't on the patient's record")

/** The patient was sent as many codes as an hour allows. */
class TooManyCodes : BusinessRuleViolation("CONSENT_TOO_MANY_CODES", "Too many codes were sent to this patient; try again later")

/** The code entered isn't the one sent. */
class WrongCode : InvalidInput("CONSENT_CODE_WRONG", "The code is wrong", listOf(FieldError("code", "Wrong")))

/** Too many wrong codes were entered; a new code is needed. */
class CodeLocked : BusinessRuleViolation("CONSENT_CODE_LOCKED", "Too many wrong codes; send a new code")

class CodeExpired : BusinessRuleViolation("CONSENT_CODE_EXPIRED", "The code has expired; send a new code")

/** Each code backs one capture; a second one needs a new code. */
class CodeUsed : BusinessRuleViolation("CONSENT_CODE_USED", "The code has been used already; send a new code")

/** The choices name a purpose or a language the notice doesn't have; [fieldErrors] names each. */
class InvalidCapture(
    errors: List<FieldError>,
) : InvalidInput("CONSENT_CAPTURE_INVALID", "The choices don't fit the notice", errors)
