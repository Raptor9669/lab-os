package com.labos.identity.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

// Expected failures of the identity module (implementation guide §5.3). Titles never contain
// what was entered, because problems can reach logs.

class InvalidPatientName : InvalidInput("IDENTITY_NAME_INVALID", "The name must have letters, and only letters, spaces and . ' -")

class InvalidBirthInput : InvalidInput("IDENTITY_BIRTH_INPUT_INVALID", "Give exactly one of date of birth, birth year or age")

class BirthDateOutOfRange : InvalidInput(
    "IDENTITY_BIRTH_DATE_OUT_OF_RANGE",
    "The birth date must be today or earlier, and at most 150 years ago",
)

class InvalidMobileNumber : InvalidInput("IDENTITY_MOBILE_INVALID", "A mobile number has ten digits and starts with 6, 7, 8 or 9")

class DuplicateContact : InvalidInput("IDENTITY_CONTACT_DUPLICATE", "Each mobile number may be given once")

class AddressTooLong : InvalidInput("IDENTITY_ADDRESS_TOO_LONG", "An address line has at most ${Address.MAX_LINE_LENGTH} characters")

class InvalidPincode : InvalidInput("IDENTITY_PINCODE_INVALID", "A pincode has six digits and doesn't start with 0")

class InvalidEmail : InvalidInput("IDENTITY_EMAIL_INVALID", "Enter one email address, such as name@example.com")

class InvalidAbhaNumber : InvalidInput("IDENTITY_ABHA_NUMBER_INVALID", "An ABHA number has 14 digits")

class InvalidAbhaAddress : InvalidInput("IDENTITY_ABHA_ADDRESS_INVALID", "An ABHA address looks like name@abdm")

class InvalidSearchQuery : InvalidInput("IDENTITY_SEARCH_QUERY_INVALID", "Search for a name, a mobile number, a patient ID or an ABHA")

class InvalidLabReference : InvalidInput(
    "IDENTITY_LAB_REFERENCE_INVALID",
    "A lab reference has 1 to ${LabReference.MAX_LENGTH} letters, digits and / . _ -, starting with a letter or digit",
)

/** Another of the lab's patients has the lab reference (ADR-036): the desk opens them instead. */
class LabReferenceTaken : BusinessRuleViolation("IDENTITY_LAB_REFERENCE_TAKEN", "Another patient has that lab reference")

/** Another of the lab's patients has the ABHA number or address (ADR-119): the desk opens them, or merges the two. */
class AbhaTaken : BusinessRuleViolation("IDENTITY_ABHA_TAKEN", "Another patient has that ABHA number or address")

/** A patient import with rows that can't be imported; nothing of it is (ADR-036). */
class InvalidPatientImport(
    errors: List<FieldError>,
) : InvalidInput("IDENTITY_PATIENT_IMPORT_INVALID", "Some rows of the patient list are invalid", errors)

class InvalidSearchCursor : InvalidInput("IDENTITY_SEARCH_CURSOR_INVALID", "The cursor doesn't come from a previous page of this search")

/** Aadhaar numbers are never stored (plan §4.2, Aadhaar Act), not even typed into a free-text field. */
class AadhaarNumberNotAllowed : BusinessRuleViolation("IDENTITY_AADHAAR_NOT_ALLOWED", "Aadhaar numbers may not be stored")

/** A practitioner that can't be added as entered, or a search for one that can't run, each reason at its field. */
class InvalidPractitioner(
    errors: List<FieldError>,
) : InvalidInput("IDENTITY_PRACTITIONER_INVALID", "The practitioner's details are invalid", errors)

/** The lab has a practitioner with the same registration or HPR ID (ADR-057): the desk chooses them instead. */
class PractitionerRegistered : BusinessRuleViolation(
    "IDENTITY_PRACTITIONER_REGISTERED",
    "The lab has a practitioner with that registration",
)

/** A merge, or its undoing, that can't be made as asked, each reason at the field it concerns (ADR-059). */
internal class InvalidMerge(
    errors: List<FieldError>,
) : InvalidInput("IDENTITY_MERGE_INVALID", "The records can't be merged as asked", errors)

/** The two records disagree on sex or birth date (ADR-103): one is corrected first, if they are one person. */
internal class MergeDetailsDiffer :
    BusinessRuleViolation(
        "IDENTITY_MERGE_DETAILS_DIFFER",
        "The records differ in sex or birth date: correct the one taken down wrong, then merge",
    )

/** A record merged into another is kept as it was (ADR-059): the desk changes the record kept instead. */
internal class PatientMerged : BusinessRuleViolation("IDENTITY_PATIENT_MERGED", "The record is merged into another: change that one")

/** The merge is already undone. */
internal class MergeUndone : BusinessRuleViolation("IDENTITY_MERGE_UNDONE", "The merge is already undone")
