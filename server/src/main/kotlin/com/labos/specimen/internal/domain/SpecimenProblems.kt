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
