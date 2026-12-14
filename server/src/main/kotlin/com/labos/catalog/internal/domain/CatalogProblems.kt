package com.labos.catalog.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.StateConflict

// Expected failures of the catalog module (implementation guide §5.3).

/** A test list with rows that can't be imported; nothing of it is. */
class InvalidTestList(
    errors: List<FieldError>,
) : InvalidInput("CATALOG_TEST_LIST_INVALID", "Some rows of the test list are invalid", errors)

class UnknownBaseTest : BusinessRuleViolation("CATALOG_BASE_TEST_UNKNOWN", "The base catalogue has no test with that code")

class RejectionNeedsReason : InvalidInput("CATALOG_REJECTION_REASON_REQUIRED", "Say why it is rejected")

class InvalidMappingCursor : InvalidInput("CATALOG_CURSOR_INVALID", "The cursor doesn't come from a previous page of mappings")

/** A version of a test that breaks the catalogue's rules (ADR-037), each named by its field. */
class InvalidTest(
    errors: List<FieldError>,
) : InvalidInput("CATALOG_TEST_INVALID", "The test is invalid", errors)

class TestCodeTaken : BusinessRuleViolation("CATALOG_TEST_CODE_TAKEN", "The lab has a test with that code already")

class TestDraftRejected : StateConflict("CATALOG_TEST_DRAFT_REJECTED", "Save the rejected draft again before it is reviewed")
