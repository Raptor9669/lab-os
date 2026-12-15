package com.labos.connect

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

/** A printer the lab can print on, as the modules that print see it. */
data class PrinterDetails(
    val id: PrinterId,
    val name: String,
    val language: PrinterLanguage,
    /** The site of the device that reaches it. */
    val siteId: SiteId,
)

/**
 * Printing through Lab Connect (guide §11.7, ADR-042), for the modules that print, such as
 * specimen's labels. It checks no permission of its own: the use case calling it has checked its
 * own.
 */
interface Printing {
    /** [printer], or null when the lab has no such printer, or it is removed, or its device is revoked. */
    fun printer(printer: PrinterId): PrinterDetails?

    /**
     * Queues [commands] for [printer], in the caller's transaction, which must exist: the job goes
     * to the printer's device once that transaction commits, and the connect API shows how it went.
     * Throws [com.labos.platform.ResourceNotFound] when [printer] can't take jobs.
     */
    fun print(
        printer: PrinterId,
        commands: ByteArray,
    ): PrintJobId
}
