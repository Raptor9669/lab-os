package com.labos.connect.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

/** The site is closed, so it takes no new devices. */
class SiteClosed : BusinessRuleViolation("CONNECT_SITE_CLOSED", "The site is closed")

/** The address the alerts go to isn't an email address. */
class InvalidOfflineAlerts :
    InvalidInput("CONNECT_OFFLINE_ALERTS_INVALID", "Alerts go to one email address", listOf(FieldError("alert.email", "Format")))

/** The device is revoked, so it takes no new printers. */
class DeviceRevoked : BusinessRuleViolation("CONNECT_DEVICE_REVOKED", "The device is revoked")

/** Another of the device's printers has the name. */
class PrinterNameTaken : BusinessRuleViolation("CONNECT_PRINTER_NAME_TAKEN", "The device has a printer of that name")

/**
 * The enrolment can't go ahead. The same for an unknown, used or expired code and for a lab that
 * isn't active, so a guesser learns nothing (ADR-042).
 */
class EnrolmentRefused :
    BusinessRuleViolation("CONNECT_ENROLMENT_REFUSED", "This code can't enrol a device: it may be mistyped, used or expired")

/** The certificate request isn't one the device CA signs: [reason] says why, for the device's log. */
class CertificateRequestInvalid(
    reason: String,
) : InvalidInput("CONNECT_CERTIFICATE_REQUEST_INVALID", "The certificate request is invalid: $reason", listOf(FieldError("csr", "Format")))

/**
 * The pairing code can't pair a signing helper: unknown, used or expired, all alike, so a guesser
 * learns nothing (ADR-049).
 */
class PairingRefused :
    BusinessRuleViolation("CONNECT_PAIRING_REFUSED", "This code can't pair a signing helper: it may be mistyped, used or expired")

/** A signing helper's name is what the signatory calls the PC it is on: 1 to [MAX_LENGTH] characters. */
class InvalidHelperName :
    InvalidInput(
        "CONNECT_SIGNING_HELPER_NAME_INVALID",
        "Name the PC the signing helper is on, in at most $MAX_LENGTH characters",
        listOf(FieldError("name", "Size")),
    ) {
    companion object {
        const val MAX_LENGTH = 100
    }
}
