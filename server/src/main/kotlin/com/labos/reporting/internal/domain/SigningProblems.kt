package com.labos.reporting.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.StateConflict

/** The staff registry has no profile for the signatory, so no certificate can be checked against their name. */
class SignatoryNotRegistered :
    StateConflict("REPORTING_SIGNATORY_NOT_REGISTERED", "Ask the lab admin to record your registration before you sign")

/** The certificate can't sign reports; its [reason] is a [com.labos.reporting.internal.signing.CertificateProblem] code. */
class CertificateRefused(
    val reason: String,
) : BusinessRuleViolation("REPORTING_CERTIFICATE_REFUSED", "This certificate can't sign reports: $reason")

/** The signatory has registered no certificate to sign with. */
class NoSigningCertificate :
    StateConflict("REPORTING_NO_SIGNING_CERTIFICATE", "Register your token's certificate from your signing helper before you sign")

/** None of the signatory's signing helpers is connected now, so there is nothing to send the batch to (ADR-049). */
class SigningHelperNotConnected :
    StateConflict(
        "REPORTING_SIGNING_HELPER_NOT_CONNECTED",
        "Start the signing helper on the PC your token is in, or pair one, before you sign",
    )

/**
 * The site's rule-pack has signatories sign only at the site, and nothing shows that the signatory
 * is there: their signing helper isn't on the network of any of the site's Lab Connect PCs (ADR-049).
 */
class PresenceNotShown :
    BusinessRuleViolation(
        "REPORTING_PRESENCE_NOT_SHOWN",
        "The site's rules have its reports signed at the site: sign from a PC on its network, with its Lab Connect PC online",
    )

/** A chosen report isn't one the signatory may sign now: the signatory engine names why. */
class SigningBlocked :
    BusinessRuleViolation("REPORTING_SIGNING_BLOCKED", "A chosen report can't be signed: open it to see why")

/** A chosen report waits for other signatories' co-signatures: the signatory has signed it, or isn't one of them (ADR-106). */
class AwaitingCoSignature :
    StateConflict("REPORTING_AWAITING_CO_SIGNATURE", "A chosen report is waiting for a co-signature from someone else")

/** The report no longer prints what its first signatory signed: its co-signing is cancelled, and it is signed afresh (ADR-106). */
class CoSigningOutdated :
    StateConflict(
        "REPORTING_CO_SIGNING_OUTDATED",
        "The report changed after it was first signed: cancel the co-signing and sign it again",
    )

/** The report has no co-signing under way to cancel. */
class NoCoSigning :
    StateConflict("REPORTING_NO_CO_SIGNING", "This report isn't waiting for a co-signature")

/** A co-signing is cancelled for a reason, of 1 to 500 characters. */
class InvalidCoSigningCancellation(
    errors: List<FieldError>,
) : InvalidInput("REPORTING_CO_SIGNING_CANCELLATION_INVALID", "Say why the co-signing is cancelled", errors)

/** A chosen report is a draft, or signed already. */
class ReportNotReady :
    StateConflict("REPORTING_REPORT_NOT_READY", "A chosen report isn't ready to sign")

/** A report with values outside their ranges was chosen with others: it needs review on its own (plan §3.5). */
class FlaggedReportInBatch :
    BusinessRuleViolation("REPORTING_FLAGGED_REPORT_IN_BATCH", "A report with flagged results is signed on its own, after review")

/** The batch was completed or lapsed, or the signatures came after it expired. */
class SignBatchClosed :
    StateConflict("REPORTING_SIGN_BATCH_CLOSED", "This batch is closed: choose the reports again")

/** The signatures came with another certificate than the one the batch was prepared for. */
class SigningCertificateChanged :
    StateConflict("REPORTING_SIGNING_CERTIFICATE_CHANGED", "The token's certificate isn't the one registered: pair the helper again")

/** A signature isn't the registered certificate's signature of what its report's batch asked for. */
class SignatureInvalid :
    BusinessRuleViolation("REPORTING_SIGNATURE_INVALID", "A signature doesn't match its report: nothing was signed")

/** The reports to sign are too many, too few, or repeated. */
class InvalidSignBatch(
    errors: List<FieldError>,
) : InvalidInput("REPORTING_SIGN_BATCH_INVALID", "Choose between one report and a batch's worth, each once", errors)

/**
 * A test on the report was validated against a sex or age the lab has since corrected (ADR-103):
 * its flags and ranges are the earlier ones until the bench reads it again.
 */
class PatientCorrectedSinceValidation :
    BusinessRuleViolation(
        "REPORTING_PATIENT_CORRECTED",
        "The patient's sex, birth date or pregnancy was corrected after tests on a chosen report were validated: " +
            "send them back to the bench first",
    )

/** A test on the report was validated after its signatory's comment was written (ADR-157): the comment is read again first. */
class CommentOutdated :
    BusinessRuleViolation(
        "REPORTING_COMMENT_OUTDATED",
        "A test on a chosen report was validated after its comment was written: read the comment again and save it, or remove it",
    )

/** A test on the report was validated against a reference range the lab has since corrected (ADR-145), until the bench reads it again. */
class RangesCorrectedSinceValidation :
    BusinessRuleViolation(
        "REPORTING_RANGES_CORRECTED",
        "A reference range was corrected after tests on a chosen report were validated: send them back to the bench first",
    )
