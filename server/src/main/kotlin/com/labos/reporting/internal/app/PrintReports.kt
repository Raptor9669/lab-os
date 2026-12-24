package com.labos.reporting.internal.app

import com.labos.connect.PrintJobId
import com.labos.connect.PrinterId
import com.labos.connect.Printing
import com.labos.connect.ReportPrinterDetails
import com.labos.connect.events.PrintJobPrinted
import com.labos.orders.OrderItems
import com.labos.orders.VisitId
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.FileStore
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantEventListener
import com.labos.platform.nowMicros
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportPrintRepository
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.domain.InvalidDelivery
import com.labos.reporting.internal.domain.PrinterElsewhere
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportHeldForDues
import com.labos.reporting.internal.domain.ReportVersion
import com.labos.reporting.internal.domain.sha256
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * What a report is printed on (ADR-082): plain paper, as it was signed, or the lab's pre-printed
 * letterhead, as its copy for it (ADR-077).
 */
internal enum class Stationery(
    val code: String,
) {
    PLAIN("plain"),
    LETTERHEAD("letterhead"),
}

/** A print of a report: its job, its printer, and the version it prints. */
internal data class ReportPrinted(
    val printJob: PrintJobId,
    val printer: ReportPrinterDetails,
    val versionNumber: Int,
)

/**
 * Prints the version in force of a visit's signed report on a report printer at the report's site,
 * through Lab Connect (REQ-REPT-024, ADR-082): the job goes to the printer's device once the print
 * commits, and the connect API says how it went. The rules that hold back a link hold back paper
 * too: a report being amended, or held for dues (ADR-072). A report with a sensitive test prints
 * only for staff who may see sensitive results, and printing it is audited as a view of it (ADR-079).
 */
@Service
internal class PrintReports(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val reports: ReportRepository,
    private val contents: ReportContents,
    private val releases: ReleaseChecks,
    private val sensitiveReports: SensitiveReports,
    private val printCopies: PrintCopies,
    private val printing: Printing,
    private val files: FileStore,
    private val prints: ReportPrintRepository,
    private val handovers: Handovers,
    private val orderItems: OrderItems,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /**
     * Prints [visitId]'s report [copies] times on [printerId], on [stationery]. A copy for letterhead
     * is rendered inside the print's transaction, in under a second.
     */
    @Transactional
    fun print(
        visitId: VisitId,
        printerId: PrinterId,
        copies: Int,
        stationery: Stationery,
    ): ReportPrinted {
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.DELIVER, Purpose.CARE)
        if (copies !in COPIES) throw InvalidDelivery(listOf(FieldError("copies", "OutOfRange")))
        val report =
            reports.findByVisit(visitId)?.takeIf { policy.allows(ReportingPermissions.DELIVER, it.siteId) }
                ?: throw ResourceNotFound("report")
        val version = releases.signedVersion(report)
        if (releases.heldFor(report.visitId) != null) throw ReportHeldForDues()
        val printer = printerAt(printerId, report)
        if (sensitiveReports.isSensitive(contents.of(report))) sensitiveReports.viewed(report, SensitiveView.PRINT, version.id)
        val pdf =
            when (stationery) {
                Stationery.PLAIN -> signedPdf(version)
                Stationery.LETTERHEAD -> printCopies.forPrinting(version.id)
            }
        val job = printing.printDocument(printer.id, pdf, copies)
        prints.insert(job, version, clock.nowMicros())
        auditLog.record(
            AuditEntry(
                "reporting.report.printed",
                "reporting.report",
                report.id.value,
                Purpose.CARE,
                detail =
                    mapOf(
                        "version" to version.id.value,
                        "printer" to printer.id.value,
                        "printJob" to job.value,
                        "copies" to copies,
                        "stationery" to stationery.code,
                    ),
            ),
        )
        return ReportPrinted(job, printer, version.number)
    }

    /**
     * Hears from connect that a print job came out: when it carried a report, the visit's tests are
     * Released (ADR-098), and its patient has it on paper (ADR-142). A job that fails or expires says
     * nothing, so they stay Authorised.
     */
    @Transactional
    fun printed(event: PrintJobPrinted) {
        val printed = prints.ofJob(event.printJobId) ?: return
        orderItems.released(printed.visitId)
        handovers.printed(printed.versionId)
    }

    /** Report printer [id], which must be at [report]'s site. */
    private fun printerAt(
        id: PrinterId,
        report: Report,
    ): ReportPrinterDetails {
        val printer = printing.reportPrinter(id) ?: throw ResourceNotFound("printer")
        if (printer.siteId != report.siteId) throw PrinterElsewhere()
        return printer
    }

    /** [version]'s PDF exactly as signed and kept. */
    private fun signedPdf(version: ReportVersion): ByteArray {
        val pdf = files.read(version.file)
        check(sha256(pdf).contentEquals(version.sha256)) { "Signed version ${version.id} no longer matches its hash" }
        return pdf
    }

    companion object {
        /** How many copies a print may make. */
        val COPIES = 1..5
    }
}

/** Hears of print jobs that came out (ADR-098). */
@Component
internal class ReportPrintListener(
    private val print: PrintReports,
) {
    @TenantEventListener
    fun on(event: PrintJobPrinted) = print.printed(event)
}
