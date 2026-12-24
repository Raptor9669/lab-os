package com.labos.specimen.internal.app

import com.labos.catalog.CollectionTiming
import com.labos.catalog.Tube
import com.labos.orders.VisitId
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
import com.labos.platform.StaffNames
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.specimen.SpecimenId
import com.labos.specimen.events.SpecimenCollected
import com.labos.specimen.events.SpecimenReceived
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.SampleIdBlockRepository
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.domain.EntryMode
import com.labos.specimen.internal.domain.InvalidBackEntry
import com.labos.specimen.internal.domain.SampleId
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.SpecimenStatus
import com.labos.specimen.internal.domain.Step
import com.labos.specimen.internal.domain.VisitAlreadyLabelled
import com.labos.specimen.internal.domain.VisitNotBackEntered
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/** A tube a back-entered visit needs: its place in the order of draw, from 1, and the tests it carries. */
internal data class TubeToEnter(
    val position: Int,
    val tube: Tube,
    val testNames: List<String>,
    val timing: CollectionTiming?,
)

/** What staff enter for a back-entered visit: when it really happened, the tubes it needs, and who may have collected them. */
internal data class BackEntryPlan(
    val occurredAt: Instant,
    val tubes: List<TubeToEnter>,
    /** The staff who collect samples at the visit's site, by name. */
    val collectors: Map<UserId, String>,
)

/** A tube as staff enter it from the paper form: its place, the pre-printed sample ID on it, its real times and who collected it. */
internal data class BackEnteredTube(
    val position: Int,
    val sampleId: String,
    val collectedAt: Instant,
    val receivedAt: Instant,
    /** Null when the form doesn't say, or names someone who no longer collects at the site. */
    val collectedBy: UserId? = null,
)

/**
 * Back-entering the samples of a visit registered on paper during an outage (ADR-092): for each
 * tube the visit needs, the pre-printed downtime label stuck on it, its real times of collection
 * and receipt and who collected it. The samples are recorded as received, with entry mode
 * back_entry; the bench accepts them as any sample. Whoever enters them is in the audit, and is
 * never taken for the collector.
 */
@Service
internal class BackEnterSamples(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val visits: Visits,
    private val staffNames: StaffNames,
    private val planTubes: PlanTubes,
    private val specimens: SpecimenRepository,
    private val blocks: SampleIdBlockRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** When back-entered visit [visitId] happened, and the tubes it needs, in the order of draw. */
    @Transactional(readOnly = true)
    fun plan(visitId: VisitId): BackEntryPlan {
        val visit = backEntered(visitId)
        if (specimens.isLabelled(visit.id)) throw VisitAlreadyLabelled()
        val names = visit.items.associate { it.id to it.testName }
        val tubes =
            planTubes.of(visit).mapIndexed { index, tube ->
                TubeToEnter(index + 1, tube.tube, tube.items.map(names::getValue), tube.timing)
            }
        return BackEntryPlan(checkNotNull(visit.backEnteredOccurredAt), tubes, collectorsAt(visit))
    }

    /** Records [entered], one for each tube back-entered visit [visitId] needs. */
    @Transactional
    fun enter(
        visitId: VisitId,
        entered: List<BackEnteredTube>,
    ): List<Specimen> {
        val visit = backEntered(visitId)
        val occurredAt = checkNotNull(visit.backEnteredOccurredAt)
        specimens.lockVisit(visit.id)
        if (specimens.isLabelled(visit.id)) throw VisitAlreadyLabelled()
        // Held still, so two back-entries can't both take one pre-printed sample ID.
        blocks.lockSite(visit.siteId)
        val planned = planTubes.of(visit)
        val now = clock.nowMicros()
        val sampleIds = checked(visit, planned.size, entered, occurredAt, now)
        val by = ActorContext.current().userId
        val made =
            entered.sortedBy { it.position }.map { tube ->
                val plan = planned[tube.position - 1]
                Specimen(
                    id = SpecimenId(Ids.new()),
                    siteId = visit.siteId,
                    sampleId = sampleIds.getValue(tube.position),
                    visitId = visit.id,
                    position = tube.position,
                    tube = plan.tube,
                    timing = plan.timing,
                    items = plan.items,
                    status = SpecimenStatus.RECEIVED,
                    // The pre-printed label was stuck on as the sample was collected.
                    labelled = Step(tube.collectedAt, tube.collectedBy),
                    collected = Step(tube.collectedAt, tube.collectedBy),
                    received = Step(tube.receivedAt, by),
                    entryMode = EntryMode.BACK_ENTRY,
                    recordedAt = now,
                )
            }
        specimens.insert(made)
        made.forEach(::recorded)
        return made
    }

    private fun backEntered(visitId: VisitId): VisitSummary {
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(SpecimenPermissions.BACK_ENTER, Purpose.CARE)
        val visit =
            visits.find(visitId)?.takeIf { policy.allows(SpecimenPermissions.BACK_ENTER, it.siteId) }
                ?: throw ResourceNotFound("visit")
        if (visit.backEnteredOccurredAt == null) throw VisitNotBackEntered()
        return visit
    }

    private fun collectorsAt(visit: VisitSummary): Map<UserId, String> = staffNames.holding(SpecimenPermissions.COLLECT, visit.siteId)

    /**
     * The sample ID of each of [entered] by its place, once each names one of the visit's [tubes]
     * places exactly once, with a valid sample ID of a downtime block of the visit's site that no
     * sample has, times from [occurredAt] to collection to receipt to [now], and as its collector, if
     * any, someone who collects at the site.
     */
    private fun checked(
        visit: VisitSummary,
        tubes: Int,
        entered: List<BackEnteredTube>,
        occurredAt: Instant,
        now: Instant,
    ): Map<Int, SampleId> {
        val errors = mutableListOf<FieldError>()
        if (entered.map { it.position }.sorted() != (1..tubes).toList()) errors += FieldError(SAMPLES, "Tubes")
        val ids = mutableMapOf<Int, SampleId>()
        val collectors = collectorsAt(visit).keys
        entered.forEachIndexed { index, tube ->
            val field = "$SAMPLES[$index]"
            sampleId(visit, tube.sampleId, "$field.sampleId", errors)?.let { id ->
                if (id in ids.values) errors += FieldError("$field.sampleId", "Duplicate") else ids[tube.position] = id
            }
            if (tube.collectedAt.isBefore(occurredAt) || tube.collectedAt.isAfter(now)) errors += FieldError("$field.collectedAt", "Range")
            if (tube.receivedAt.isBefore(tube.collectedAt) ||
                tube.receivedAt.isAfter(now)
            ) {
                errors += FieldError("$field.receivedAt", "Range")
            }
            if (tube.collectedBy != null && tube.collectedBy !in collectors) errors += FieldError("$field.collectedBy", "Unavailable")
        }
        if (errors.isNotEmpty()) throw InvalidBackEntry(errors)
        return ids
    }

    /** [typed] as a sample ID of a downtime block of [visit]'s site that no sample has; null, with the reason in [errors], otherwise. */
    private fun sampleId(
        visit: VisitSummary,
        typed: String,
        field: String,
        errors: MutableList<FieldError>,
    ): SampleId? {
        val id =
            when (val parsed = SampleId.parse(typed, field)) {
                is SampleId.Result.Refused -> {
                    errors += parsed.error
                    return null
                }

                is SampleId.Result.Parsed -> {
                    parsed.id
                }
            }
        val problem =
            when {
                blocks.downtimeBlockOf(visit.siteId, id.serial) == null -> "NotDowntime"
                specimens.find(id) != null -> "Used"
                else -> null
            }
        if (problem != null) errors += FieldError(field, problem)
        return id.takeIf { problem == null }
    }

    private fun recorded(specimen: Specimen) {
        auditLog.record(
            AuditEntry(
                "specimen.sample.back-entered",
                "specimen.specimen",
                specimen.id.value,
                Purpose.CARE,
                detail =
                    listOfNotNull(specimen.collected?.by?.let { "collectedBy" to it.value }).toMap() +
                        mapOf(
                            "sampleId" to specimen.sampleId.value,
                            "visit" to specimen.visitId.value,
                            "tube" to specimen.tube.code,
                            "collectedAt" to checkNotNull(specimen.collected).at.toString(),
                            "receivedAt" to checkNotNull(specimen.received).at.toString(),
                        ),
            ),
        )
        val tenant = TenantContext.current()
        val collected = checkNotNull(specimen.collected).at
        val received = checkNotNull(specimen.received).at
        events.publishEvent(SpecimenCollected(Ids.new(), tenant, collected, specimen.id, specimen.siteId, specimen.visitId))
        events.publishEvent(SpecimenReceived(Ids.new(), tenant, received, specimen.id, specimen.siteId, specimen.visitId))
    }

    private companion object {
        const val SAMPLES = "samples"
    }
}
