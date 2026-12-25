package com.labos.results.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

/** A value or reason staff entered breaks a rule. */
class InvalidValue(
    errors: List<FieldError>,
) : InvalidInput("RESULTS_VALUE_INVALID", "The value or reason isn't valid", errors)

/** A reason that can't say why values are withdrawn from their test (ADR-144). */
class InvalidWithdrawal(
    errors: List<FieldError>,
) : InvalidInput("RESULTS_WITHDRAWAL_INVALID", "The reason isn't valid", errors)

/** The test has no value to withdraw (ADR-144). */
class NothingToWithdraw : BusinessRuleViolation("RESULTS_NOTHING_TO_WITHDRAW", "The test has no values to withdraw")

/** A batch of validations breaks a rule: empty, too long, or naming a test twice. */
class InvalidBatch(
    errors: List<FieldError>,
) : InvalidInput("RESULTS_BATCH_INVALID", "The tests to validate aren't valid", errors)

/** The test's result is validated, so it takes no more values (REQ-RSLT-005). */
class TestValidated : BusinessRuleViolation("RESULTS_TEST_VALIDATED", "The test is validated, so its values don't change")

/** The test was cancelled at its visit, so its result takes no values and isn't validated (ADR-100). */
class TestCancelled : BusinessRuleViolation("RESULTS_TEST_CANCELLED", "The test was cancelled, so its result doesn't change")

/** The test's sample was rejected, so this result is set aside: the recollected sample has the test's result (ADR-102). */
class TestSampleRejected :
    BusinessRuleViolation("RESULTS_SAMPLE_REJECTED", "The sample was rejected, so this result is set aside and doesn't change")

/** A parameter has no value yet, so the test can't be validated (REQ-RSLT-005). */
class ValuesMissing : BusinessRuleViolation("RESULTS_VALUES_MISSING", "Every parameter needs a value before the test is validated")

/** An analyzer sent a value in another unit, so the test can't be validated until one is entered (REQ-RSLT-004). */
class UnitMismatch :
    BusinessRuleViolation("RESULTS_UNIT_MISMATCH", "A value came in another unit: enter it in the test's unit before validating")

/** An analyzer sent a value without a unit, and no approved mapping says which it is in, so a person enters it (REQ-RSLT-030). */
class UnitMissing :
    BusinessRuleViolation("RESULTS_UNIT_MISSING", "A value came without a unit: enter it in the test's unit before validating")

/** An analyzer sent a value outside the parameter's answer list, so the test can't be validated until an answer is entered (ADR-067). */
class NotInList :
    BusinessRuleViolation("RESULTS_NOT_IN_LIST", "A value isn't one of its answers: enter one of them before validating")

/** An analyzer sent a value beyond what the parameter can be in anyone, so the test can't be validated until one replaces it (ADR-160). */
class ImpossibleValue :
    BusinessRuleViolation(
        "RESULTS_IMPOSSIBLE_VALUE",
        "A value is beyond what is possible: run the sample again or enter it before validating",
    )

/** A value came from an analyzer whose QC of the test failed, and the violation is open (REQ-RSLT-015, ADR-083). */
class QcGateClosed :
    BusinessRuleViolation(
        "RESULTS_QC_GATE_CLOSED",
        "QC of the test failed on the analyzer: validate once the violation is resolved",
    )

/** No QC run of the test passed on the analyzer in the hours the lab asks for, and the lab holds results without one (ADR-145). */
class QcMissing :
    BusinessRuleViolation("RESULTS_QC_MISSING", "No QC of the test passed on the analyzer in time: run QC, then validate")

/** A test in a batch has a value that needs looking at on its own (REQ-RSLT-006). */
class ReviewNeeded :
    BusinessRuleViolation("RESULTS_REVIEW_NEEDED", "A test has a value that must be looked at: validate it on its own after looking at it")

/** A call about a critical value breaks a rule: whom, the number, or the read-back (ADR-068). */
class InvalidCriticalCall(
    errors: List<FieldError>,
) : InvalidInput("RESULTS_CRITICAL_CALL_INVALID", "The call isn't valid", errors)

/** The lab's call time is outside what it may set (ADR-068). */
class InvalidCriticalPolicy(
    errors: List<FieldError>,
) : InvalidInput("RESULTS_CRITICAL_POLICY_INVALID", "The call time or the escalation contact isn't valid", errors)

/** The alert is closed, so it takes no more calls (ADR-068). */
class AlertClosed : BusinessRuleViolation("RESULTS_ALERT_CLOSED", "The alert is closed: someone was told, or its value was replaced")

/** An import of earlier results with rows that can't be imported; nothing of it is (ADR-093). */
class InvalidHistoryImport(
    errors: List<FieldError>,
) : InvalidInput("RESULTS_HISTORY_IMPORT_INVALID", "Some rows of the earlier results are invalid", errors)
