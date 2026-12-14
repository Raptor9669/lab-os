package com.labos.catalog.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

// Expected failures of the catalog module (implementation guide §5.3).

/** A test list with rows that can't be imported; nothing of it is. */
class InvalidTestList(
    errors: List<FieldError>,
) : InvalidInput("CATALOG_TEST_LIST_INVALID", "Some rows of the test list are invalid", errors)

class UnknownBaseTest : BusinessRuleViolation("CATALOG_BASE_TEST_UNKNOWN", "The base catalogue has no test with that code")

class RejectionNeedsReason : InvalidInput("CATALOG_REJECTION_REASON_REQUIRED", "Say why the mapping is rejected")

class InvalidMappingCursor : InvalidInput("CATALOG_CURSOR_INVALID", "The cursor doesn't come from a previous page of mappings")
