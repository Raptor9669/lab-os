package com.labos.instruments.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

/** Another of the lab's analyzers that isn't retired has the name. */
class AnalyzerNameTaken : BusinessRuleViolation("INSTRUMENTS_ANALYZER_NAME_TAKEN", "Another analyzer has that name")

/** Another analyzer listens on the port of the same device. */
class ListenPortTaken : BusinessRuleViolation("INSTRUMENTS_LISTEN_PORT_TAKEN", "Another analyzer listens on that port of the device")

/** Another analyzer is on the serial port of the same device. */
class SerialPortTaken : BusinessRuleViolation("INSTRUMENTS_SERIAL_PORT_TAKEN", "Another analyzer is on that serial port of the device")

/** The device is unknown, revoked or at a site the staff member doesn't work at, so it can't reach an analyzer. */
class DeviceUnavailable :
    BusinessRuleViolation("INSTRUMENTS_DEVICE_UNAVAILABLE", "The device isn't an active Lab Connect device of a site you work at")

/** The analyzer is retired, so it changes no more. */
class AnalyzerRetired : BusinessRuleViolation("INSTRUMENTS_ANALYZER_RETIRED", "The analyzer is retired")

/** The analyzer has no approved mapping, so it has no interface to validate yet. */
class AnalyzerUnmapped : BusinessRuleViolation("INSTRUMENTS_ANALYZER_UNMAPPED", "The analyzer has no approved mappings to validate")

/** Another of the analyzer's mappings that isn't retired has the code. */
class MappingCodeTaken : BusinessRuleViolation("INSTRUMENTS_MAPPING_CODE_TAKEN", "The analyzer has a mapping for that code")

/** The mapping is retired, so it changes no more. */
class MappingRetired : BusinessRuleViolation("INSTRUMENTS_MAPPING_RETIRED", "The mapping is retired")

/** The result is no longer in the unmatched queue: someone assigned or dismissed it. */
class ResultResolved : BusinessRuleViolation("INSTRUMENTS_RESULT_RESOLVED", "The result is no longer in the unmatched queue")

/** The lab hasn't accepted a sample with the ID named, so a result can't be assigned to it. */
class SampleUnknown : BusinessRuleViolation("INSTRUMENTS_SAMPLE_UNKNOWN", "The lab hasn't accepted a sample with that ID")

/** The analyzer's code has no approved mapping, so the result can't be assigned to a test. */
class ResultUnmapped : BusinessRuleViolation("INSTRUMENTS_RESULT_UNMAPPED", "The analyzer's code for the result has no approved mapping")

/** The sample has two tests the analyzer's code may be for, so nothing says which the result is (ADR-144). */
class ResultAmbiguous :
    BusinessRuleViolation("INSTRUMENTS_RESULT_AMBIGUOUS", "The sample has two tests the result may be for")

/** The sample wasn't accepted for the test the result's code maps to. */
class ResultNotOrdered : BusinessRuleViolation(
    "INSTRUMENTS_RESULT_NOT_ORDERED",
    "The sample wasn't accepted for the test the result is for",
)

/** A dismissal's reason breaks a rule. */
class InvalidDismissal(
    errors: List<FieldError>,
) : InvalidInput("INSTRUMENTS_DISMISSAL_INVALID", "The reason isn't valid", errors)
