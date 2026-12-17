package com.labos.specimen.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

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

/** An accepted sample's tests have started, so it isn't rejected after (ADR-063). */
internal class SampleAlreadyAccepted : BusinessRuleViolation("SPECIMEN_ALREADY_ACCEPTED", "The sample was accepted")

/** A rejection's note, or a recollection task's closing note, that is blank or too long. */
internal class InvalidRejection(
    errors: List<FieldError>,
) : InvalidInput("SPECIMEN_REJECTION_INVALID", "Check the note", errors)

/** A recollection task is settled once: a closed task is recollected never, a recollected one closed never. */
internal class RecollectionSettled : BusinessRuleViolation("SPECIMEN_RECOLLECTION_CLOSED", "The recollection task is already settled")

/** A period of days whose end comes before its start, or that is longer than a year. */
internal class InvalidPeriod(
    errors: List<FieldError>,
) : InvalidInput("SPECIMEN_PERIOD_INVALID", "Check the period", errors)
