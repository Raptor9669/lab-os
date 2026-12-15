package com.labos.specimen.internal.app

import com.labos.catalog.Tests
import com.labos.orders.VisitId
import com.labos.orders.Visits
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.domain.OrderOfDraw
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.SpecimenStatus
import com.labos.specimen.internal.domain.Step
import com.labos.specimen.internal.domain.VisitAlreadyLabelled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Makes a visit's labels (REQ-SPEC-002, ADR-041): a sample for each tube its tests need, in the
 * order of draw, each with the next sample ID of the visit's site.
 */
@Service
internal class MakeLabels(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val visits: Visits,
    private val tests: Tests,
    private val specimens: SpecimenRepository,
    private val sampleIds: SampleIdIssuer,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun make(visitId: VisitId): List<Specimen> {
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(SpecimenPermissions.MAKE_LABELS, Purpose.CARE)
        // A visit at a site the staff member doesn't work at is no visit to them.
        val visit =
            visits.find(visitId)?.takeIf { policy.allows(SpecimenPermissions.MAKE_LABELS, it.siteId) }
                ?: throw ResourceNotFound("visit")
        specimens.lockVisit(visit.id)
        // Checked under the visit's lock, so two requests for one visit can't both pass.
        if (specimens.isLabelled(visit.id)) throw VisitAlreadyLabelled()
        val tubes = tests.tubes(visit.items.map { it.testVersionId })
        val planned = OrderOfDraw.plan(visit.items.map { it.id to tubes.getValue(it.testVersionId) })
        val now = clock.nowMicros()
        val labelled = Step(now, ActorContext.current().userId)
        val made =
            planned.zip(sampleIds.draw(visit.siteId, planned.size, now)).mapIndexed { index, (tube, sampleId) ->
                Specimen(
                    id = SpecimenId(Ids.new()),
                    siteId = visit.siteId,
                    sampleId = sampleId,
                    visitId = visit.id,
                    position = index + 1,
                    tube = tube.tube,
                    items = tube.items,
                    status = SpecimenStatus.LABELLED,
                    labelled = labelled,
                )
            }
        specimens.insert(made)
        made.forEach(::recorded)
        return made
    }

    private fun recorded(specimen: Specimen) {
        auditLog.record(
            AuditEntry(
                "specimen.sample.labelled",
                "specimen.specimen",
                specimen.id.value,
                Purpose.CARE,
                detail =
                    mapOf(
                        "sampleId" to specimen.sampleId.value,
                        "visit" to specimen.visitId.value,
                        "tube" to specimen.tube.code,
                    ),
            ),
        )
    }
}
