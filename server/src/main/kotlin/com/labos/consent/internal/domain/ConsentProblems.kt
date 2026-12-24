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

/** The patient has no mobile number on record, so no code can confirm their choices (ADR-030). */
class NoMobileOnRecord : BusinessRuleViolation(
    "CONSENT_NO_MOBILE_ON_RECORD",
    "The patient has no mobile number on record to send a code to",
)

/** The patient may be under 18, and the number isn't a parent's or guardian's, who chooses for them (ADR-132). */
class GuardianNumberNeeded : BusinessRuleViolation(
    "CONSENT_GUARDIAN_NUMBER_NEEDED",
    "A parent's or guardian's mobile number on the record confirms a child's choices",
)

/** The invitation's link no longer lets the patient choose: it was answered, replaced or has expired (ADR-031). */
class InvitationClosed : BusinessRuleViolation("CONSENT_INVITATION_CLOSED", "This invitation is closed")

/** The patient was sent as many codes as an hour allows. */
class TooManyCodes : BusinessRuleViolation("CONSENT_TOO_MANY_CODES", "Too many codes were sent to this patient; try again later")

/** The code entered isn't the one sent. */
class WrongCode : InvalidInput("CONSENT_CODE_WRONG", "The code is wrong", listOf(FieldError("code", "Wrong")))

/** Too many wrong codes were entered; a new code is needed. */
class CodeLocked : BusinessRuleViolation("CONSENT_CODE_LOCKED", "Too many wrong codes; send a new code")

class CodeExpired : BusinessRuleViolation("CONSENT_CODE_EXPIRED", "The code has expired; send a new code")

/** Each code backs one capture; a second one needs a new code. */
class CodeUsed : BusinessRuleViolation("CONSENT_CODE_USED", "The code has been used already; send a new code")

/** An invitation names a language the notice doesn't have; [fieldErrors] names it. */
class InvalidInvitation(
    errors: List<FieldError>,
) : InvalidInput("CONSENT_INVITATION_INVALID", "The invitation doesn't fit the notice", errors)

/** The choices name a purpose or a language the notice doesn't have; [fieldErrors] names each. */
class InvalidCapture(
    errors: List<FieldError>,
) : InvalidInput("CONSENT_CAPTURE_INVALID", "The choices don't fit the notice", errors)

/** The purposes to withdraw are missing, repeated, or ones the patient doesn't consent to; [fieldErrors] names each (ADR-032). */
class InvalidWithdrawal(
    errors: List<FieldError>,
) : InvalidInput("CONSENT_WITHDRAWAL_INVALID", "The purposes to withdraw are invalid", errors)

/** What the patient asks doesn't fit the request's type or the lab's languages; [fieldErrors] names each (ADR-033). */
class InvalidRightsRequest(
    errors: List<FieldError>,
) : InvalidInput("CONSENT_RIGHTS_REQUEST_INVALID", "The request is incomplete or invalid", errors)

/** The closing doesn't fit the request; [fieldErrors] names each (ADR-033). */
class InvalidClosure(
    errors: List<FieldError>,
) : InvalidInput("CONSENT_CLOSURE_INVALID", "The answer doesn't fit the request", errors)

/** The request is closed already, so nothing about it changes (ADR-033). */
class RightsRequestClosed : BusinessRuleViolation("CONSENT_RIGHTS_REQUEST_CLOSED", "This request is closed")

/** The patient's identity is checked already for this request (ADR-033). */
class IdentityChecked : BusinessRuleViolation("CONSENT_IDENTITY_CHECKED", "The patient's identity is checked already")

/** The incident's report, or an assessment, note or step taken on it, is incomplete or invalid; [fieldErrors] names each (ADR-034). */
class InvalidBreach(
    errors: List<FieldError>,
) : InvalidInput("CONSENT_BREACH_INVALID", "The incident's details are incomplete or invalid", errors)

/** The incident is closed, so nothing about it changes (ADR-034). */
class BreachClosed : BusinessRuleViolation("CONSENT_BREACH_CLOSED", "This incident is closed")

/** The step needs the incident assessed first (ADR-034). */
class BreachNotAssessed : BusinessRuleViolation("CONSENT_BREACH_NOT_ASSESSED", "Assess the incident first")

/** The latest assessment says this duty isn't required for the incident (ADR-034). */
class ObligationNotRequired : BusinessRuleViolation(
    "CONSENT_BREACH_NOT_REQUIRED",
    "The assessment says this isn't required for the incident",
)

/** This duty is recorded as done already (ADR-034). */
class ObligationDone : BusinessRuleViolation("CONSENT_BREACH_OBLIGATION_DONE", "This is recorded already")

/** Counsel hasn't approved a breach notice template for this notice yet (ADR-034). */
class BreachTemplateMissing : BusinessRuleViolation(
    "CONSENT_BREACH_TEMPLATE_MISSING",
    "There is no approved template for this notice yet",
)

/** The Board's report needs the facts and the remedial measures in the assessment (ADR-034). */
class BreachReportIncomplete : BusinessRuleViolation(
    "CONSENT_BREACH_REPORT_INCOMPLETE",
    "Add the facts and the remedial measures to the assessment first",
)

/** No patient on the incident's list is unreachable, so there is nobody to record as told another way (REQ-CONS-009). */
class NobodyUnreachable : BusinessRuleViolation(
    "CONSENT_BREACH_NOBODY_UNREACHABLE",
    "No patient on this incident's list is waiting to be told another way",
)

/** The incident has duties still due, so it can't close yet (ADR-034). */
class BreachObligationsOutstanding : BusinessRuleViolation(
    "CONSENT_BREACH_OBLIGATIONS_OUTSTANDING",
    "Each duty must be done, or not required, before the incident closes",
)

/** The Board's report follows its intimation, which hasn't been recorded yet (ADR-034). */
class BoardNotIntimated : BusinessRuleViolation("CONSENT_BREACH_BOARD_NOT_INTIMATED", "Record the Board's intimation first")

/** A coverage report covers whole days, from a day to the same day or later, a year at most (REQ-CONS-011). */
class InvalidCoveragePeriod(
    errors: List<FieldError>,
) : InvalidInput("CONSENT_COVERAGE_PERIOD_INVALID", "The period must end on or after its first day, within a year", errors)

/** The cursor of a list of patients without consent comes only from its previous page. */
class InvalidCoverageCursor : InvalidInput("CONSENT_COVERAGE_CURSOR_INVALID", "The cursor doesn't come from a previous page of this list")
