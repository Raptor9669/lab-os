package com.labos.quality.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.StateConflict

/** A control material's name, lot, level or expiry breaks a rule. */
class InvalidMaterial(
    errors: List<FieldError>,
) : InvalidInput("QUALITY_MATERIAL_INVALID", "The control material isn't valid", errors)

/** The lab already has a material of that name, lot and level. */
class MaterialExists : StateConflict("QUALITY_MATERIAL_EXISTS", "There is already a control material of that name, lot and level")

/** The material is retired, or past its expiry on the day of the run, so it takes no values (REQ-QUAL-001). */
class MaterialUnusable : BusinessRuleViolation("QUALITY_MATERIAL_UNUSABLE", "The control material is retired or past its expiry")

/** A target's mean, SD or source breaks a rule. */
class InvalidTarget(
    errors: List<FieldError>,
) : InvalidInput("QUALITY_TARGET_INVALID", "The target isn't valid", errors)

/** The analyzer doesn't measure the parameter by an approved mapping, or it isn't numeric (REQ-QUAL-002). */
class NotMeasured :
    BusinessRuleViolation("QUALITY_NOT_MEASURED", "The analyzer doesn't measure that numeric parameter by an approved mapping")

/** The analyzer is retired, so it takes no targets or runs. */
class AnalyzerRetired : BusinessRuleViolation("QUALITY_ANALYZER_RETIRED", "The analyzer is retired")

/** The hours a QC run counts for are outside what the lab may set (ADR-145). */
class InvalidQcRequirement(
    errors: List<FieldError>,
) : InvalidInput("QUALITY_REQUIREMENT_INVALID", "The hours aren't valid", errors)

/** The rules chosen for a test break a rule: none, or one that isn't a rejection rule (REQ-QUAL-004). */
class InvalidRules(
    errors: List<FieldError>,
) : InvalidInput("QUALITY_RULES_INVALID", "Choose at least one of the rejection rules", errors)

/** A run's time or values break a rule. */
class InvalidRun(
    errors: List<FieldError>,
) : InvalidInput("QUALITY_RUN_INVALID", "The QC run isn't valid", errors)

/** A value of the run has no target to be compared with (REQ-QUAL-002). */
class TargetMissing : BusinessRuleViolation("QUALITY_TARGET_MISSING", "Set a target for every material and parameter of the run first")

/** A control's sample ID on an analyzer breaks a rule (REQ-QUAL-013). */
class InvalidControlId(
    errors: List<FieldError>,
) : InvalidInput("QUALITY_CONTROL_ID_INVALID", "The control's sample ID isn't valid", errors)

/** The reason for dismissing a QC value breaks a rule (REQ-QUAL-014). */
class InvalidDismissal(
    errors: List<FieldError>,
) : InvalidInput("QUALITY_DISMISSAL_INVALID", "Say why the value isn't recorded", errors)

/** The QC value was recorded or dismissed already. */
class ReadingResolved : StateConflict("QUALITY_READING_RESOLVED", "The value is already recorded or dismissed")

/** The violation's corrective action, or what its review of the results at risk found, is missing or breaks a rule. */
class InvalidResolution(
    errors: List<FieldError>,
) : InvalidInput("QUALITY_RESOLUTION_INVALID", "Describe the corrective action and what the review found", errors)

/** The violation's corrective action is already recorded; it is never changed (REQ-QUAL-015). */
class ActionRecorded : StateConflict("QUALITY_ACTION_RECORDED", "The corrective action is already recorded")

/** The violation is already resolved. */
class ViolationResolved : StateConflict("QUALITY_VIOLATION_RESOLVED", "The violation is already resolved")

/** No run since the violation both passed the rejection rules and ran what failed (REQ-QUAL-005). */
class PassingRunMissing :
    BusinessRuleViolation(
        "QUALITY_PASSING_RUN_MISSING",
        "Run QC again for the parameters and levels that failed, and pass the rejection rules, before resolving the violation",
    )

/** The Levey-Jennings period breaks a rule: backwards, or longer than 93 days (REQ-QUAL-006). */
class InvalidPeriod(
    errors: List<FieldError>,
) : InvalidInput("QUALITY_PERIOD_INVALID", "The period isn't valid", errors)

/** An accreditation's certificate number, dates, symbol, scope or suspension reason breaks a rule. */
class InvalidAccreditation(
    errors: List<FieldError>,
) : InvalidInput("QUALITY_ACCREDITATION_INVALID", "The accreditation isn't valid", errors)

/** The site already holds an accreditation: renew that one instead (REQ-QUAL-007). */
class AccreditationExists : StateConflict("QUALITY_ACCREDITATION_EXISTS", "The site already holds an accreditation")

/** A LIS verification's period or review note breaks a rule (REQ-QUAL-009, REQ-QUAL-010). */
class InvalidVerification(
    errors: List<FieldError>,
) : InvalidInput("QUALITY_VERIFICATION_INVALID", "The LIS verification isn't valid", errors)

/** The LIS verification is already reviewed (REQ-QUAL-010). */
class VerificationReviewed : StateConflict("QUALITY_VERIFICATION_REVIEWED", "The LIS verification is already reviewed")

/** The old LIS's export for a parallel-run comparison has rows that can't be read; nothing is compared (ADR-094). */
class InvalidParallelRun(
    errors: List<FieldError>,
) : InvalidInput("QUALITY_PARALLEL_RUN_INVALID", "Some rows of the export are invalid", errors)

/** An explanation of a parallel-run difference that is empty or too long. */
class InvalidExplanation(
    errors: List<FieldError>,
) : InvalidInput("QUALITY_EXPLANATION_INVALID", "The explanation isn't valid", errors)

/** The difference is explained already; an explanation is never changed (REQ-QUAL-012). */
class DifferenceExplained : StateConflict("QUALITY_DIFFERENCE_EXPLAINED", "The difference is explained already")
