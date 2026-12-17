package com.labos.specimen.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.nowMicros
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.RackRepository
import com.labos.specimen.internal.domain.InvalidRack
import com.labos.specimen.internal.domain.Placement
import com.labos.specimen.internal.domain.Rack
import com.labos.specimen.internal.domain.RackId
import com.labos.specimen.internal.domain.RackNotEmpty
import com.labos.specimen.internal.domain.RackTemperature
import com.labos.specimen.internal.domain.Step
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A rack as staff see it: with its site's name, and how many samples it holds. */
internal data class RackSummary(
    val rack: Rack,
    val siteName: String,
    val occupied: Int,
)

/** A rack and the samples in it, row by row. */
internal data class RackContents(
    val summary: RackSummary,
    val placements: List<Placement>,
)

/** What the lab admin asks for in a new rack. */
internal data class NewRack(
    val siteId: SiteId,
    val name: String,
    val rows: Int,
    val columns: Int,
    val temperature: RackTemperature,
)

/** Each site's racks (REQ-SPEC-009, ADR-064): staff see those of their sites, and the lab admin adds and retires them. */
@Service
internal class Racks(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val racks: RackRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** The racks in use at [site], or at every site the staff member sees samples at. */
    @Transactional(readOnly = true)
    fun list(site: SiteId?): List<RackSummary> {
        allowed(SpecimenPermissions.VIEW_SAMPLES)
        val visible =
            sites
                .all()
                .filter { (site == null || it.id == site) && policy.allows(SpecimenPermissions.VIEW_SAMPLES, it.id) }
                .associate { it.id to it.name }
        if (visible.isEmpty()) return emptyList()
        val inUse = racks.inUse(visible.keys)
        val occupied = racks.occupied(inUse.map { it.id })
        return inUse.map { RackSummary(it, visible.getValue(it.siteId), occupied[it.id] ?: 0) }
    }

    @Transactional(readOnly = true)
    fun get(id: RackId): RackContents {
        allowed(SpecimenPermissions.VIEW_SAMPLES)
        val rack = racks.find(id)?.takeIf { policy.allows(SpecimenPermissions.VIEW_SAMPLES, it.siteId) } ?: throw ResourceNotFound("rack")
        val placements = racks.placements(rack.id)
        return RackContents(summaryOf(rack, placements.size), placements)
    }

    @Transactional
    fun add(request: NewRack): RackSummary {
        allowed(SpecimenPermissions.MANAGE_RACKS)
        val name = request.name.trim()
        val site = sites.find(request.siteId)?.takeIf { it.open && policy.allows(SpecimenPermissions.MANAGE_RACKS, it.id) }
        val errors =
            listOfNotNull(
                if (site == null) FieldError("siteId", "Unknown") else null,
                nameError(name, site?.id),
                if (request.rows !in 1..Rack.MAX_ROWS) FieldError("rows", "Range") else null,
                if (request.columns !in 1..Rack.MAX_COLUMNS) FieldError("columns", "Range") else null,
            )
        if (errors.isNotEmpty() || site == null) throw InvalidRack(errors)
        val now = Step(clock.nowMicros(), ActorContext.current().userId)
        val rack = Rack(RackId(Ids.new()), site.id, name, request.rows, request.columns, request.temperature, now.at, now.by)
        racks.insert(rack)
        audit("specimen.rack.added", rack, mapOf("name" to rack.name, "site" to site.id.value))
        return RackSummary(rack, site.name, 0)
    }

    /** Retires an empty rack; a rack already retired stays as it is. */
    @Transactional
    fun retire(id: RackId): RackSummary {
        allowed(SpecimenPermissions.MANAGE_RACKS)
        val rack =
            racks.find(id, lock = true)?.takeIf { policy.allows(SpecimenPermissions.MANAGE_RACKS, it.siteId) }
                ?: throw ResourceNotFound("rack")
        if (!rack.inUse) return summaryOf(rack, 0)
        if ((racks.occupied(listOf(rack.id))[rack.id] ?: 0) > 0) throw RackNotEmpty()
        val retired = Step(clock.nowMicros(), ActorContext.current().userId)
        racks.retire(rack.id, retired)
        audit("specimen.rack.retired", rack, mapOf("name" to rack.name))
        return summaryOf(rack.copy(retiredAt = retired.at), 0)
    }

    private fun nameError(
        name: String,
        site: SiteId?,
    ): FieldError? =
        when {
            name.isEmpty() -> FieldError("name", "Required")
            name.length > Rack.MAX_NAME -> FieldError("name", "Size")
            site != null && racks.nameTaken(site, name) -> FieldError("name", "Taken")
            else -> null
        }

    private fun summaryOf(
        rack: Rack,
        occupied: Int,
    ): RackSummary = RackSummary(rack, checkNotNull(sites.find(rack.siteId)) { "A rack's site stays" }.name, occupied)

    private fun allowed(permission: String) {
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(permission, Purpose.CARE)
    }

    private fun audit(
        action: String,
        rack: Rack,
        detail: Map<String, Any>,
    ) {
        auditLog.record(AuditEntry(action, "specimen.storage-rack", rack.id.value, Purpose.CARE, detail = detail))
    }
}
