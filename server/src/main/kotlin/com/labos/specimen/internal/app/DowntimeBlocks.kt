package com.labos.specimen.internal.app

import com.labos.connect.PrintJobId
import com.labos.connect.PrinterDetails
import com.labos.connect.PrinterId
import com.labos.connect.Printing
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.nowMicros
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.DowntimeBlock
import com.labos.specimen.internal.db.SampleIdBlockRepository
import com.labos.specimen.internal.domain.InvalidDowntimeBlock
import com.labos.specimen.internal.domain.InvalidLabelRun
import com.labos.specimen.internal.domain.Labels
import com.labos.specimen.internal.domain.PrinterElsewhere
import com.labos.specimen.internal.domain.SampleId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** A print of a run of a downtime block's labels. */
internal data class DowntimeLabelsPrinted(
    val printJob: PrintJobId,
    val printer: PrinterDetails,
    val first: SampleId,
    val last: SampleId,
)

/**
 * The downtime kit's labels (ADR-092): the lab admin reserves blocks of sample IDs for a site's
 * pre-printed labels, sees how many of each back-entry has used, and prints a block's labels, or a
 * run of them, on a label printer at its site.
 */
@Service
internal class DowntimeBlocks(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val blocks: SampleIdBlockRepository,
    private val sampleIds: SampleIdIssuer,
    private val printing: Printing,
    private val templates: LabelTemplates,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** The downtime blocks at the staff member's sites, the newest first. */
    @Transactional(readOnly = true)
    fun list(): List<DowntimeBlock> {
        require()
        val visible = sites.all().map { it.id }.filter { policy.allows(SpecimenPermissions.MANAGE_DOWNTIME, it) }
        return if (visible.isEmpty()) emptyList() else blocks.downtime(visible)
    }

    /** Reserves a downtime block of [size] sample IDs for [siteId]. */
    @Transactional
    fun reserve(
        siteId: SiteId,
        size: Int,
    ): DowntimeBlock {
        require()
        val site = sites.find(siteId)?.takeIf { policy.allows(SpecimenPermissions.MANAGE_DOWNTIME, it.id) }
        val errors =
            buildList {
                if (site == null || !site.open) add(FieldError(SITE, "Unavailable"))
                if (size !in MIN_SIZE..MAX_SIZE) add(FieldError(SIZE, "Range"))
            }
        if (errors.isNotEmpty()) throw InvalidDowntimeBlock(errors)
        val now = clock.nowMicros()
        val by = checkNotNull(ActorContext.current().userId) { "Staff reserve downtime blocks" }
        val block = sampleIds.reserveDowntime(checkNotNull(site).id, size, now, by)
        auditLog.record(
            AuditEntry(
                "specimen.downtime-block.reserved",
                "specimen.downtime-block",
                block.id,
                Purpose.CARE,
                mapOf("site" to site.id.value, "first" to SampleId.of(block.first).value, "last" to SampleId.of(block.last).value),
            ),
        )
        return DowntimeBlock(block.id, site.id, block.first, block.last, used = 0, createdAt = now)
    }

    /**
     * Prints the labels of block [id] on [printerId], from its [from]th sample ID to its [to]th,
     * counted from 1, or all of them when neither is given; at most [MAX_RUN] in one print.
     */
    @Transactional
    fun print(
        id: UUID,
        printerId: PrinterId,
        from: Int?,
        to: Int?,
    ): DowntimeLabelsPrinted {
        require()
        val block =
            blocks.downtimeBlock(id)?.takeIf { policy.allows(SpecimenPermissions.MANAGE_DOWNTIME, it.siteId) }
                ?: throw ResourceNotFound("downtime-block")
        val start = from ?: 1
        val end = to ?: block.size
        val errors =
            buildList {
                if (start !in 1..block.size) add(FieldError(FROM, "Range"))
                if (end !in start..block.size) add(FieldError(TO, "Range"))
                if (end - start + 1 > MAX_RUN) add(FieldError(TO, "TooMany"))
            }
        if (errors.isNotEmpty()) throw InvalidLabelRun(errors)
        val printer = printing.printer(printerId) ?: throw ResourceNotFound("printer")
        if (printer.siteId != block.siteId) throw PrinterElsewhere()
        val site = checkNotNull(sites.find(block.siteId)) { "A block's site stays" }
        val ids = (block.first + start - 1..block.first + end - 1).map(SampleId::of)
        val job = printing.print(printer.id, templates.render(printer.language, ids.map { Labels.downtime(it, site.code) }))
        auditLog.record(
            AuditEntry(
                "specimen.downtime-labels.printed",
                "specimen.downtime-block",
                block.id,
                Purpose.CARE,
                mapOf("first" to ids.first().value, "last" to ids.last().value, "printer" to printer.id.value, "printJob" to job.value),
            ),
        )
        return DowntimeLabelsPrinted(job, printer, ids.first(), ids.last())
    }

    private fun require() {
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(SpecimenPermissions.MANAGE_DOWNTIME, Purpose.CARE)
    }

    companion object {
        /** The fewest and most sample IDs a downtime block holds (ADR-092). */
        const val MIN_SIZE = 50
        const val MAX_SIZE = 1000

        /** The most labels one print carries. */
        const val MAX_RUN = 250

        private const val SITE = "siteId"
        private const val SIZE = "size"
        private const val FROM = "from"
        private const val TO = "to"
    }
}
