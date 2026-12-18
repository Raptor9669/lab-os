package com.labos.connect

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.SiteId

/** The commands a label printer takes (guide §10.7): ZPL for Zebra and compatibles, TSPL for TSC and compatibles. */
enum class PrinterLanguage(
    val code: String,
) {
    ZPL("zpl"),
    TSPL("tspl"),
    ;

    companion object {
        fun fromCode(code: String): PrinterLanguage = entries.first { it.code == code }
    }
}

/** What a printer prints (ADR-082): labels from printer commands, or reports from PDFs. */
enum class PrinterKind(
    val code: String,
) {
    LABEL("label"),
    REPORT("report"),
    ;

    companion object {
        fun fromCode(code: String): PrinterKind = entries.first { it.code == code }
    }
}

/** A label printer the lab can print on, as the modules that print see it. */
data class PrinterDetails(
    val id: PrinterId,
    val name: String,
    val language: PrinterLanguage,
    /** The site of the device that reaches it. */
    val siteId: SiteId,
)

/** A report printer the lab can print on (ADR-082). */
data class ReportPrinterDetails(
    val id: PrinterId,
    val name: String,
    /** The site of the device whose PC has it. */
    val siteId: SiteId,
)

/** A document too large for one message to its device (ADR-082). */
class DocumentTooLarge(
    maxBytes: Int,
) : BusinessRuleViolation("CONNECT_DOCUMENT_TOO_LARGE", "The document is larger than the $maxBytes bytes a print job can carry")

/**
 * Printing through Lab Connect (guide §11.7, ADR-042, ADR-082), for the modules that print, such as
 * specimen's labels and reporting's reports. It checks no permission of its own: the use case
 * calling it has checked its own.
 *
 * A job is queued in the caller's transaction, which must exist: it goes to the printer's device
 * once that transaction commits, and the connect API shows how it went.
 */
interface Printing {
    /** Label printer [printer], or null when the lab has no such label printer, or it is removed, or its device is revoked. */
    fun printer(printer: PrinterId): PrinterDetails?

    /** Queues [commands] for label printer [printer]. Throws [com.labos.platform.ResourceNotFound] when it can't take them. */
    fun print(
        printer: PrinterId,
        commands: ByteArray,
    ): PrintJobId

    /** Report printer [printer], or null when the lab has no such report printer, or it is removed, or its device is revoked. */
    fun reportPrinter(printer: PrinterId): ReportPrinterDetails?

    /**
     * Queues [pdf] for report printer [printer], to print [copies] times. Throws
     * [com.labos.platform.ResourceNotFound] when it can't take it, and [DocumentTooLarge].
     */
    fun printDocument(
        printer: PrinterId,
        pdf: ByteArray,
        copies: Int,
    ): PrintJobId
}
