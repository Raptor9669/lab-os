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

/** A draft saved before tests named their department; saving it again with one lets it be approved (ADR-047). */
class TestNeedsDepartment :
    StateConflict("CATALOG_TEST_DEPARTMENT_MISSING", "Save the draft with its department before it is approved")

/** A draft whose ranges leave some patients out, approved without saying why that is right (ADR-129). */
class TestHasRangeGaps :
    BusinessRuleViolation("CATALOG_TEST_RANGE_GAPS", "Some patients have no reference range: add it, or say why none is right")

class TestDraftRejected : StateConflict("CATALOG_TEST_DRAFT_REJECTED", "Save the rejected draft again before it is reviewed")

/** A panel that breaks the catalogue's rules (ADR-113), each named by its field. */
class InvalidPanel(
    errors: List<FieldError>,
) : InvalidInput("CATALOG_PANEL_INVALID", "The panel is invalid", errors)

/** A package that breaks the catalogue's rules (ADR-052), each named by its field. */
class InvalidPackage(
    errors: List<FieldError>,
) : InvalidInput("CATALOG_PACKAGE_INVALID", "The package is invalid", errors)
