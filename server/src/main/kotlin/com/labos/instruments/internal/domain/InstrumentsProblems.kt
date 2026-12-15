package com.labos.instruments.internal.domain

import com.labos.platform.BusinessRuleViolation

/** Another of the lab's analyzers that isn't retired has the name. */
class AnalyzerNameTaken : BusinessRuleViolation("INSTRUMENTS_ANALYZER_NAME_TAKEN", "Another analyzer has that name")

/** Another analyzer listens on the port of the same device. */
class ListenPortTaken : BusinessRuleViolation("INSTRUMENTS_LISTEN_PORT_TAKEN", "Another analyzer listens on that port of the device")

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
