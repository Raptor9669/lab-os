package com.labos.labconnect.agent

import org.apache.pdfbox.Loader
import org.apache.pdfbox.printing.PDFPageable
import java.awt.print.PrinterException
import java.awt.print.PrinterJob
import java.io.IOException
import javax.print.PrintService
import javax.print.PrintServiceLookup
import javax.print.attribute.HashPrintRequestAttributeSet
import javax.print.attribute.standard.Copies
import javax.print.attribute.standard.JobName
import javax.print.attribute.standard.Media
import javax.print.attribute.standard.MediaTray

/** Where the agent prints a document job (ADR-082). */
internal fun interface DocumentPort {
    /**
     * Prints [pdf] on the print queue [queue], from [tray] when one is named, [copies] times; throws
     * [DocumentNotPrinted] when it can't.
     */
    fun print(
        queue: String,
        tray: String?,
        copies: Int,
        pdf: ByteArray,
    )
}

/** Why a document didn't print, in words the lab can act on. */
internal class DocumentNotPrinted(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * The PC's print queues, through the operating system's print service, with PDFBox laying the PDF
 * out (guide §11.7). A Windows service sees only printers installed for the whole machine. The job
 * is named for Lab OS alone, as print queues show job names to anyone at the PC.
 */
internal class SystemPrintQueues(
    private val services: () -> List<PrintService> = { PrintServiceLookup.lookupPrintServices(null, null).toList() },
) : DocumentPort {
    override fun print(
        queue: String,
        tray: String?,
        copies: Int,
        pdf: ByteArray,
    ) {
        val service =
            services().firstOrNull { it.name.equals(queue, ignoreCase = true) }
                ?: throw DocumentNotPrinted("There is no printer named “$queue” on this PC")
        val attributes =
            HashPrintRequestAttributeSet().apply {
                add(Copies(copies))
                add(JobName(JOB_NAME, null))
                if (tray != null) add(trayOf(service, tray))
            }
        try {
            Loader.loadPDF(pdf).use { document ->
                val job = PrinterJob.getPrinterJob()
                job.printService = service
                job.jobName = JOB_NAME
                job.setPageable(PDFPageable(document))
                job.print(attributes)
            }
        } catch (exception: IOException) {
            throw DocumentNotPrinted("The document couldn't be read: ${exception.message}", exception)
        } catch (exception: PrinterException) {
            throw DocumentNotPrinted("“${service.name}” didn't take the document: ${exception.message}", exception)
        }
    }

    /** [service]'s tray of [name], whatever its case. */
    private fun trayOf(
        service: PrintService,
        name: String,
    ): MediaTray =
        (service.getSupportedAttributeValues(Media::class.java, null, null) as? Array<*>)
            .orEmpty()
            .filterIsInstance<MediaTray>()
            .firstOrNull { it.toString().equals(name, ignoreCase = true) }
            ?: throw DocumentNotPrinted("“${service.name}” has no tray named “$name”")

    private companion object {
        const val JOB_NAME = "Lab OS report"
    }
}
