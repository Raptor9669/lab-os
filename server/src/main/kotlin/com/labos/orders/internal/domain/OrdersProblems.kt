package com.labos.orders.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.StateConflict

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

/** A reference lab that can't be added as asked, each reason at the field it concerns (ADR-066). */
internal class InvalidReferenceLab(
    errors: List<FieldError>,
) : InvalidInput("ORDERS_REFERENCE_LAB_INVALID", "The reference lab can't be added as asked", errors)

/** A send-out that can't be made as asked, each reason at the field it concerns. */
internal class InvalidSendOut(
    errors: List<FieldError>,
) : InvalidInput("ORDERS_SEND_OUT_INVALID", "The tests can't be sent out as asked", errors)

/** A test is sent out once its sample is accepted, and only while it is in process. */
internal class NotInProcess : BusinessRuleViolation("ORDERS_NOT_IN_PROCESS", "The test isn't in process")

/** A file or report number that can't be recorded as the reference lab's report. */
internal class InvalidSendOutReport(
    field: String,
    reason: String,
) : InvalidInput("ORDERS_SEND_OUT_REPORT_INVALID", "The reference lab's report can't be recorded", listOf(FieldError(field, reason)))

/** A reason that can't say why a test came back from its reference lab undone (ADR-143). */
internal class InvalidSendOutReturn(
    reason: String,
) : InvalidInput("ORDERS_SEND_OUT_RETURN_INVALID", "The reason can't be kept", listOf(FieldError("reason", reason)))

/** A test comes back from its reference lab only until its values are entered. */
internal class SendOutPast : BusinessRuleViolation("ORDERS_SEND_OUT_PAST", "The test has gone past the reference lab")

/** A send-out keeps the report first received for it. */
internal class SendOutReceived : BusinessRuleViolation("ORDERS_SEND_OUT_RECEIVED", "The reference lab's report was received already")

/** A review of a back-entered visit with a note too long, or blank where one was given. */
internal class InvalidBackEntryReview(
    errors: List<FieldError>,
) : InvalidInput("ORDERS_BACK_ENTRY_REVIEW_INVALID", "Check the note", errors)

/** A back-entered visit is reviewed once (ADR-092). */
internal class BackEntryReviewed : StateConflict("ORDERS_BACK_ENTRY_REVIEWED", "The back-entered visit is already reviewed")

/** A visit is ordered a test once, even if it was cancelled since (ADR-100, ADR-112). */
internal class TestAlreadyOrdered : BusinessRuleViolation("ORDERS_TEST_ALREADY_ORDERED", "The visit was ordered the test already")

/** A visit takes as many tests as a quote prices. */
internal class VisitFull : BusinessRuleViolation("ORDERS_VISIT_FULL", "The visit has as many tests as it takes")

/** Every test of the visit is on a signed report, which changes only by an amendment (ADR-073, ADR-112). */
internal class EveryTestReported : BusinessRuleViolation("ORDERS_REPORT_SIGNED", "Every test of the visit is on a signed report")

/** The test has no active version, so it can't be ordered. */
internal class TestNotOrderable : BusinessRuleViolation("ORDERS_TEST_NOT_ORDERABLE", "The test has no active version")

/** The test has no price on the visit's rate card, nor at the walk-in rate where the card allows it. */
internal class TestNotPriced : BusinessRuleViolation("ORDERS_TEST_NOT_PRICED", "The test has no price on the visit's rate card")
