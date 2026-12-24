package com.labos.specimen.internal.app

import com.labos.connect.PrinterId
import com.labos.orders.OrderItemId
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.specimen.SpecimenId
import com.labos.specimen.events.SpecimenAliquoted
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.domain.InvalidAliquot
import com.labos.specimen.internal.domain.NotAccepted
import com.labos.specimen.internal.domain.SampleRef
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.SpecimenStatus
import com.labos.specimen.internal.domain.Step
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** An aliquot as poured, and its label's print when a printer was named. */
internal data class PouredAliquot(
    val aliquot: Specimen,
    val labelPrint: LabelsPrinted?,
)

/**
 * Pours aliquots from accepted samples (REQ-SPEC-012, ADR-065): a sample of the same visit, site and
 * tube, with the site's next sample ID, accepted as it is poured, which takes the tests chosen.
 */
@Service
internal class Aliquots(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val specimens: SpecimenRepository,
    private val sampleIds: SampleIdIssuer,
    private val visits: Visits,
    private val labels: PrintLabels,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** Pours an aliquot from sample [id] for [items], printing its label on [printer] when one is named. */
    @Transactional
    fun pour(
        id: SpecimenId,
        items: List<OrderItemId>,
        printer: PrinterId?,
    ): PouredAliquot {
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(SpecimenPermissions.ALIQUOT, Purpose.CARE)
        // Held still, so two aliquots never take the same test.
        val sample =
            specimens.lockAndFind(id)?.takeIf { policy.allows(SpecimenPermissions.ALIQUOT, it.siteId) }
                ?: throw ResourceNotFound("sample")
        if (sample.status != SpecimenStatus.ACCEPTED) throw NotAccepted()
        val taken = items.distinct()
        val visit = checkNotNull(visits.find(sample.visitId)) { "A sample's visit stays" }
        if (!visit.workOf(sample.items).map { it.orderItemId }.containsAll(taken)) {
            throw InvalidAliquot(listOf(FieldError("orderItemIds", "NotCarried")))
        }
        specimens.lockVisit(sample.visitId)
        val now = Step(clock.nowMicros(), ActorContext.current().userId)
        val aliquot =
            Specimen(
                id = SpecimenId(Ids.new()),
                siteId = sample.siteId,
                sampleId = sampleIds.draw(sample.siteId, 1, now.at).single(),
                visitId = sample.visitId,
                position = specimens.nextPosition(sample.visitId),
                tube = sample.tube,
                timing = sample.timing,
                items = sample.items.filter { it in taken },
                status = SpecimenStatus.ACCEPTED,
                labelled = now,
                collected = sample.collected,
                sending = sample.sending,
                received = sample.received,
                accepted = now,
                remarks = sample.remarks,
                aliquotOf = SampleRef(sample.id, sample.sampleId),
            )
        specimens.insertAliquot(aliquot)
        auditLog.record(
            AuditEntry(
                "specimen.sample.aliquoted",
                "specimen.specimen",
                aliquot.id.value,
                Purpose.CARE,
                detail =
                    mapOf(
                        "sampleId" to aliquot.sampleId.value,
                        "aliquotOf" to sample.id.value,
                        "tests" to aliquot.items.size,
                    ),
            ),
        )
        announce(aliquot, sample, visit, now)
        val printed = printer?.let { labels.send(visit, it, specimens.ofVisit(visit.id), listOf(aliquot)) }
        return PouredAliquot(checkNotNull(specimens.find(aliquot.id)), printed)
    }

    private fun announce(
        aliquot: Specimen,
        sample: Specimen,
        visit: VisitSummary,
        poured: Step,
    ) {
        events.publishEvent(
            SpecimenAliquoted(
                Ids.new(),
                TenantContext.current(),
                poured.at,
                aliquot.id,
                aliquot.siteId,
                aliquot.visitId,
                aliquot.sampleId.value,
                sample.id,
                visit.workOf(aliquot.items),
            ),
        )
    }
}
