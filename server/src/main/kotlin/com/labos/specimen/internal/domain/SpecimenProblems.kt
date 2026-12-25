package com.labos.specimen.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.specimen.KeepReason

/** A visit's labels are made once; add-on tests and recollection add samples later (ADR-041). */
internal class VisitAlreadyLabelled : BusinessRuleViolation("SPECIMEN_VISIT_LABELLED", "The visit's labels are already made")

/** A sample is received only once its collection is recorded. */
internal class NotCollected : BusinessRuleViolation("SPECIMEN_NOT_COLLECTED", "The sample's collection isn't recorded yet")

/** A sample is accepted only once its receipt is recorded. */
internal class NotReceived : BusinessRuleViolation("SPECIMEN_NOT_RECEIVED", "The sample's receipt isn't recorded yet")

/** The lab has drawn every serial a sample ID can hold. */
internal class SampleIdsUsedUp : BusinessRuleViolation("SPECIMEN_IDS_USED_UP", "The lab has no sample IDs left")

/** A search for samples that gives neither a visit nor a sample ID, both, or a sample ID that isn't one. */
internal class InvalidSpecimenQuery(
    errors: List<FieldError> = emptyList(),
) : InvalidInput("SPECIMEN_QUERY_INVALID", "Give a visit or a sample ID", errors)

/** Labels print once the visit's labels are made, and so its samples drawn. */
internal class VisitNotLabelled : BusinessRuleViolation("SPECIMEN_VISIT_NOT_LABELLED", "The visit's labels aren't made yet")

/** A visit's labels print at its own site, where its samples are collected. */
internal class PrinterElsewhere : BusinessRuleViolation("SPECIMEN_PRINTER_ELSEWHERE", "The printer isn't at the visit's site")

/** A reprint names samples of the visit it prints for. */
internal class NotOfVisit : BusinessRuleViolation("SPECIMEN_NOT_OF_VISIT", "A sample named isn't one of the visit's")

/** A rejected sample stays rejected: its tests are tested on its recollection (ADR-063). */
internal class SampleRejected : BusinessRuleViolation("SPECIMEN_REJECTED", "The sample was rejected")

/** A stored or disposed sample's testing is over, so it isn't rejected (ADR-102). */
internal class SampleAlreadyAccepted :
    BusinessRuleViolation("SPECIMEN_ALREADY_ACCEPTED", "The sample was accepted and disposed of, so it isn't rejected")

/** A rejection's note, or a recollection task's closing note, that is blank or too long. */
internal class InvalidRejection(
    errors: List<FieldError>,
) : InvalidInput("SPECIMEN_REJECTION_INVALID", "Check the note", errors)

/** Every test of the rejected sample was cancelled, so the patient isn't asked back (ADR-100). */
internal class NothingToRecollect :
    BusinessRuleViolation("SPECIMEN_NOTHING_TO_RECOLLECT", "The sample's tests were all cancelled, so there is nothing to recollect")

/** A recollection task is settled once: a closed task is recollected never, a recollected one closed never. */
internal class RecollectionSettled : BusinessRuleViolation("SPECIMEN_RECOLLECTION_CLOSED", "The recollection task is already settled")

/** The patient agreed to messages by neither WhatsApp nor SMS, or has no mobile number on their record (ADR-087). */
internal class PatientNotReachable :
    BusinessRuleViolation("SPECIMEN_PATIENT_NOT_REACHABLE", "The patient has no mobile number, or hasn't agreed to messages; call them")

/** A period of days whose end comes before its start, or that is longer than a year. */
internal class InvalidPeriod(
    errors: List<FieldError>,
) : InvalidInput("SPECIMEN_PERIOD_INVALID", "Check the period", errors)

/** A rack to add that isn't at one of the lab's open sites, or whose name or grid is wrong. */
internal class InvalidRack(
    errors: List<FieldError>,
) : InvalidInput("SPECIMEN_RACK_INVALID", "Check the rack", errors)

/** A rack holding samples is emptied before it is retired. */
internal class RackNotEmpty : BusinessRuleViolation("SPECIMEN_RACK_NOT_EMPTY", "The rack holds samples")

/** Samples are stored once accepted for testing (ADR-064). */
internal class NotAccepted : BusinessRuleViolation("SPECIMEN_NOT_ACCEPTED", "The sample isn't accepted yet")

/** A disposed sample is gone. */
internal class SampleDisposed : BusinessRuleViolation("SPECIMEN_DISPOSED", "The sample was disposed of")

/** A sample is stored at its own site. */
internal class RackElsewhere : BusinessRuleViolation("SPECIMEN_RACK_ELSEWHERE", "The rack is at another site")

/** A position holds one sample at a time. */
internal class PositionTaken : BusinessRuleViolation("SPECIMEN_POSITION_TAKEN", "Another sample is at that position")

/** A rack with every position taken. */
internal class RackFull : BusinessRuleViolation("SPECIMEN_RACK_FULL", "The rack has no free position")

/** A storage that names no rack in use, or a position that isn't one of the rack's. */
internal class InvalidStorage(
    errors: List<FieldError>,
) : InvalidInput("SPECIMEN_STORAGE_INVALID", "Check the rack and position", errors)

/** An aliquot for a test its sample doesn't carry. */
internal class InvalidAliquot(
    errors: List<FieldError>,
) : InvalidInput("SPECIMEN_ALIQUOT_INVALID", "Check the tests", errors)

/** Retention that names a tube type twice, or days out of range. */
internal class InvalidRetention(
    errors: List<FieldError>,
) : InvalidInput("SPECIMEN_RETENTION_INVALID", "Check the days", errors)

/** Only accepted, stored or rejected samples are disposed of. */
internal class NotDisposable(
    errors: List<FieldError>,
) : BusinessRuleViolation("SPECIMEN_NOT_DISPOSABLE", "The sample isn't one to dispose of", errors)

/**
 * A sample with a test still to validate is kept: the test may need it again. A sample that can't be tested is
 * rejected. [reason] is the first of those the [errors] give, one for each sample still needed.
 */
internal class SampleStillNeeded(
    reason: KeepReason,
    errors: List<FieldError>,
) : BusinessRuleViolation(
        when (reason) {
            KeepReason.TEST_UNFINISHED -> "SPECIMEN_TESTS_PENDING"
            KeepReason.CRITICAL_ALERT_OPEN -> "SPECIMEN_CRITICAL_ALERT_OPEN"
            KeepReason.REPORT_UNSIGNED -> "SPECIMEN_REPORT_UNSIGNED"
        },
        "A sample is still needed: ${reason.code}",
        errors,
    )

/** A downtime block of a size out of range, or for a site the lab doesn't have. */
internal class InvalidDowntimeBlock(
    errors: List<FieldError>,
) : InvalidInput("SPECIMEN_DOWNTIME_BLOCK_INVALID", "Check the site and the number of labels", errors)

/** A run of a downtime block's labels that isn't within it. */
internal class InvalidLabelRun(
    errors: List<FieldError>,
) : InvalidInput("SPECIMEN_LABEL_RUN_INVALID", "Check the labels to print", errors)

/**
 * Back-entered samples that don't fit the visit: a tube it doesn't need, or one missing; a sample ID
 * that isn't valid, isn't from a downtime block of the visit's site, or is used; or times out of order.
 */
internal class InvalidBackEntry(
    errors: List<FieldError>,
) : InvalidInput("SPECIMEN_BACK_ENTRY_INVALID", "Check the tubes, their sample IDs and times", errors)

/** Only a back-entered visit takes back-entered samples (ADR-092). */
internal class VisitNotBackEntered : BusinessRuleViolation("SPECIMEN_VISIT_NOT_BACK_ENTERED", "The visit wasn't back-entered")

/** A test without stability limits is never added to a sample already taken: nobody can say it still keeps (ADR-112). */
internal class NoStabilityLimits : BusinessRuleViolation("SPECIMEN_NO_STABILITY_LIMITS", "The test has no stability limits")

/** The visit has no accepted sample in the tube the added test needs (ADR-112). */
internal class NoSampleForTest : BusinessRuleViolation("SPECIMEN_NO_SAMPLE_FOR_TEST", "No accepted sample of the visit suits the test")

/** The visit's sample is older than the added test's stability limits allow (ADR-112). */
internal class PastStability : BusinessRuleViolation("SPECIMEN_PAST_STABILITY", "The sample is past the test's stability limits")
