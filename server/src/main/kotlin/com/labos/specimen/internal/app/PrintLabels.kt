package com.labos.specimen.internal.app

import com.labos.connect.PrintJobId
import com.labos.connect.PrinterDetails
import com.labos.connect.PrinterId
import com.labos.connect.Printing
import com.labos.identity.PatientNames
import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.todayInIst
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.domain.Labels
import com.labos.specimen.internal.domain.NotOfVisit
import com.labos.specimen.internal.domain.PrinterElsewhere
import com.labos.specimen.internal.domain.SampleId
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.VisitNotLabelled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A print of a visit's labels: its job, its printer, and the samples whose labels it prints. */
internal data class LabelsPrinted(
    val printJob: PrintJobId,
    val printer: PrinterDetails,
    val sampleIds: List<SampleId>,
)

/**
 * Prints a visit's labels, or reprints some of them, on a label printer at the visit's site
 * (REQ-SPEC-005, ADR-042): one print job with a label for each sample, in the order of draw,
 * which goes to the printer's Lab Connect device once the print commits. Each sample's print is
 * audited, so a quality review can follow every label made.
 */
@Service
internal class PrintLabels(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val visits: Visits,
    private val specimens: SpecimenRepository,
    private val printing: Printing,
    private val templates: LabelTemplates,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** The labels of [only] those of the visit's samples, or of all of them. */
    @Transactional
    fun print(
        visitId: VisitId,
        printerId: PrinterId,
        only: Set<SpecimenId>?,
    ): LabelsPrinted {
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(SpecimenPermissions.MAKE_LABELS, Purpose.CARE)
        val visit =
            visits.find(visitId)?.takeIf { policy.allows(SpecimenPermissions.MAKE_LABELS, it.siteId) }
                ?: throw ResourceNotFound("visit")
        val samples = specimens.ofVisit(visit.id)
        return send(visit, printerId, samples, chosen(samples, only))
    }

    /**
     * Prints the labels of [printed], of [visit]'s [samples], on [printerId] at the visit's site: for
     * a use case that has checked its own permission, such as pouring an aliquot (ADR-065).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun send(
        visit: VisitSummary,
        printerId: PrinterId,
        samples: List<Specimen>,
        printed: List<Specimen>,
    ): LabelsPrinted {
        val printer = printing.printer(printerId) ?: throw ResourceNotFound("printer")
        if (printer.siteId != visit.siteId) throw PrinterElsewhere()
        val name = PatientNames.inCapitalLatin(visit.patientName)
        val today = clock.todayInIst()
        val labels = printed.map { Labels.of(it, samples.size, visit, name, today) }
        val job = printing.print(printer.id, templates.render(printer.language, labels))
        printed.forEach { specimen ->
            auditLog.record(
                AuditEntry(
                    "specimen.label.printed",
                    "specimen.specimen",
                    specimen.id.value,
                    Purpose.CARE,
                    detail =
                        mapOf(
                            "sampleId" to specimen.sampleId.value,
                            "visit" to visit.id.value,
                            "printer" to printer.id.value,
                            "printJob" to job.value,
                        ),
                ),
            )
        }
        return LabelsPrinted(job, printer, printed.map { it.sampleId })
    }

    /** Those of a visit's [samples] that [only] names, or all of them. */
    private fun chosen(
        samples: List<Specimen>,
        only: Set<SpecimenId>?,
    ): List<Specimen> {
        if (samples.isEmpty()) throw VisitNotLabelled()
        if (only == null) return samples
        if (!samples.map { it.id }.containsAll(only)) throw NotOfVisit()
        return samples.filter { it.id in only }
    }
}
