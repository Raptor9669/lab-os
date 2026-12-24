package com.labos.statutory.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.StaleVersion
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.platform.todayInIst
import com.labos.statutory.internal.StatutoryPermissions
import com.labos.statutory.internal.db.WasteRepository
import com.labos.statutory.internal.domain.ClosedBag
import com.labos.statutory.internal.domain.HandoverForm
import com.labos.statutory.internal.domain.InvalidHandover
import com.labos.statutory.internal.domain.InvalidRegisterPeriod
import com.labos.statutory.internal.domain.InvalidWasteBag
import com.labos.statutory.internal.domain.RegisterPeriod
import com.labos.statutory.internal.domain.WasteBag
import com.labos.statutory.internal.domain.WasteBagExists
import com.labos.statutory.internal.domain.WasteBagNotWaiting
import com.labos.statutory.internal.domain.WasteHandover
import com.labos.statutory.internal.domain.WasteRegister
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * Keeping the biomedical-waste register (REQ-STAT-001, REQ-STAT-002, ADR-109): a bag is recorded as
 * it is closed, weighed and labelled, and leaves with others in a handover to the treatment
 * facility. A wrong entry is struck out, never changed, and only while the bag is still here.
 */
@Service
internal class KeepWasteRegister(
    private val policy: Policy,
    private val sites: Sites,
    private val waste: WasteRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Records a bag closed now at [siteId]. */
    @Transactional
    fun close(
        siteId: SiteId,
        closed: ClosedBag,
    ): WasteBag {
        requireSite(siteId, StatutoryPermissions.RECORD_WASTE)
        val cleaned = closed.copy(barcode = closed.barcode.trim())
        cleaned.errors().let { if (it.isNotEmpty()) throw InvalidWasteBag(it) }
        val bag =
            WasteBag(
                id = Ids.new(),
                siteId = siteId,
                closed = cleaned,
                closedAt = clock.nowMicros(),
                closedBy = actor(),
                handoverId = null,
                struckOut = null,
                version = 1,
            )
        if (!waste.insertIfNew(bag)) throw WasteBagExists()
        audit(
            "statutory.waste-bag.closed",
            BAG,
            bag.id,
            mapOf("site" to siteId.value, "category" to cleaned.category, "weightGrams" to cleaned.weightGrams),
        )
        return bag
    }

    /** Strikes out bag [id]'s entry, seen at [version], for [reason]. */
    @Transactional
    fun strikeOut(
        id: UUID,
        version: Int,
        reason: String,
    ): WasteBag {
        policy.require(StatutoryPermissions.CORRECT_WASTE, Purpose.STATUTORY)
        val bag =
            waste.lock(id)?.takeIf { policy.allows(StatutoryPermissions.CORRECT_WASTE, it.siteId) } ?: throw ResourceNotFound("waste bag")
        if (bag.version != version) throw StaleVersion()
        val struckOut = bag.strikeOut(reason, clock.nowMicros(), actor())
        waste.strikeOut(struckOut)
        audit("statutory.waste-bag.struck-out", BAG, id, mapOf("site" to bag.siteId.value))
        return struckOut
    }

    /** Hands [bags], all waiting at [siteId], to the treatment facility now. */
    @Transactional
    fun handOver(
        siteId: SiteId,
        bags: List<UUID>,
        form: HandoverForm,
    ): WasteHandover {
        requireSite(siteId, StatutoryPermissions.RECORD_WASTE)
        val cleaned =
            HandoverForm(
                facility = form.facility.trim(),
                vehicleNumber = form.vehicleNumber.trim().uppercase(),
                collectorName = form.collectorName.trim(),
                receiptNumber = form.receiptNumber?.trim()?.ifEmpty { null },
            )
        val chosen = bags.toSet()
        val errors = cleaned.errors() + listOfNotNull(FieldError("bagIds", "Duplicate").takeIf { chosen.size != bags.size })
        if (errors.isNotEmpty()) throw InvalidHandover(errors)
        val waiting = waste.lockAll(chosen).filter { it.siteId == siteId && it.handoverId == null && it.struckOut == null }
        if (chosen.isEmpty() || waiting.size != chosen.size) throw WasteBagNotWaiting()
        val handover = WasteHandover(Ids.new(), siteId, cleaned, clock.nowMicros(), actor())
        waste.handOver(handover, chosen)
        audit(
            "statutory.waste.handed-over",
            HANDOVER,
            handover.id,
            mapOf("site" to siteId.value, "bags" to chosen.size, "weightGrams" to waiting.sumOf { it.closed.weightGrams }),
        )
        return handover
    }

    private fun requireSite(
        siteId: SiteId,
        permission: String,
    ) {
        policy.require(permission, Purpose.STATUTORY)
        sites.find(siteId)?.takeIf { policy.allows(permission, it.id) } ?: throw ResourceNotFound("site")
    }

    private fun audit(
        action: String,
        entity: String,
        id: UUID,
        detail: Map<String, Any>,
    ) = auditLog.record(AuditEntry(action, entity, id, Purpose.STATUTORY, detail))

    private fun actor(): UserId = checkNotNull(ActorContext.current().userId) { "Only staff keep the waste register" }

    private companion object {
        const val BAG = "statutory.waste-bag"
        const val HANDOVER = "statutory.waste-handover"
    }
}

/** Reads the biomedical-waste register (REQ-STAT-003), at the sites the staff member works at. */
@Service
internal class FindWaste(
    private val policy: Policy,
    private val sites: Sites,
    private val waste: WasteRepository,
    private val clock: Clock,
) {
    /** The bags waiting at [siteId] for the treatment facility, the longest first. */
    @Transactional(readOnly = true)
    fun waiting(siteId: SiteId): Listing<WasteBag> {
        requireSite(siteId)
        return Listing.first(WAITING_LIMIT) { waste.waiting(siteId, it) }
    }

    /** [siteId]'s register over [period]. */
    @Transactional(readOnly = true)
    fun register(
        siteId: SiteId,
        from: LocalDate,
        until: LocalDate,
    ): WasteRegister {
        requireSite(siteId)
        val period = RegisterPeriod(from, until)
        period.errors(clock.todayInIst()).let { if (it.isNotEmpty()) throw InvalidRegisterPeriod(it) }
        return waste.register(siteId, period)
    }

    private fun requireSite(siteId: SiteId) {
        policy.require(StatutoryPermissions.VIEW_WASTE, Purpose.STATUTORY)
        sites.find(siteId)?.takeIf { policy.allows(StatutoryPermissions.VIEW_WASTE, it.id) } ?: throw ResourceNotFound("site")
    }

    private companion object {
        /** Bags leave every day or two, so a site has far fewer waiting. */
        const val WAITING_LIMIT = 500
    }
}
