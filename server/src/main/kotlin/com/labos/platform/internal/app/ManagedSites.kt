package com.labos.platform.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.LastOpenSite
import com.labos.platform.ManagedSite
import com.labos.platform.NewSite
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteChange
import com.labos.platform.SiteCodeTaken
import com.labos.platform.SiteId
import com.labos.platform.SiteManagement
import com.labos.platform.StaleVersion
import com.labos.platform.atUtc
import com.labos.platform.internal.db.SiteRepository
import com.labos.platform.internal.db.jooq.tables.records.SiteRecord
import com.labos.platform.internal.rulepacks.RulePackCatalogue
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** The current lab's sites, added and changed by our own team (REQ-PLAT-031, ADR-146). */
@Service
internal class ManagedSites(
    private val sites: SiteRepository,
    private val catalogue: RulePackCatalogue,
    private val auditLog: AuditLog,
    private val clock: Clock,
) : SiteManagement {
    @Transactional(readOnly = true)
    override fun all(): List<ManagedSite> = sites.findAll().map(::toManaged)

    @Transactional
    override fun add(site: NewSite): ManagedSite {
        // Held still, so two sites added at once can't both take the code.
        sites.lockAll()
        if (sites.findAll().any { it.code == site.code }) throw SiteCodeTaken()
        val id = SiteId.new()
        sites.insert(id, site.code, site.name, site.stateCode, site.pincode, clock.nowMicros().atUtc(), by())
        auditLog.record(AuditEntry("platform.site.created", ENTITY, id.value, purpose = null))
        return toManaged(checkNotNull(sites.findById(id)))
    }

    @Transactional
    override fun change(
        site: SiteId,
        change: SiteChange,
        expectedVersion: Int,
    ): ManagedSite {
        // Held still, so two sites closed at once can't leave the lab without one.
        sites.lockAll()
        val before = sites.findById(site) ?: throw ResourceNotFound("site")
        if (before.version != expectedVersion) throw StaleVersion()
        val moved = change.stateCode != before.stateCode
        val changed =
            mapOf(
                "name" to (change.name != before.name),
                "state" to moved,
                "pincode" to (change.pincode != before.pincode),
                "status" to (change.open != before.isOpen),
            )
        if (changed.values.none { it }) return toManaged(before)
        if (before.isOpen && !change.open && sites.findAll().count { it.isOpen } == 1) throw LastOpenSite()

        val updated = sites.change(site, change, clearStateDetails = moved, expectedVersion, clock.nowMicros().atUtc(), by())
        if (!updated) throw StaleVersion()
        auditLog.record(AuditEntry("platform.site.changed", ENTITY, site.value, purpose = null, detail = changed + ("open" to change.open)))
        return toManaged(checkNotNull(sites.findById(site)))
    }

    private fun by() = ActorContext.current().userId?.value

    private val SiteRecord.isOpen: Boolean get() = status == SiteRules.OPEN

    private fun toManaged(site: SiteRecord) =
        ManagedSite(
            id = SiteId(site.id),
            code = site.code,
            name = site.name,
            stateCode = site.stateCode,
            pincode = site.pincode,
            open = site.isOpen,
            rules = catalogue.forState(site.stateCode).name,
            version = site.version,
        )

    private companion object {
        const val ENTITY = "platform.site"
    }
}
