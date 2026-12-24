package com.labos.connect.internal.app

import com.labos.connect.internal.ConnectFeatures
import com.labos.connect.internal.ConnectPermissions
import com.labos.connect.internal.db.OfflineAlertRepository
import com.labos.connect.internal.domain.InvalidOfflineAlerts
import com.labos.connect.internal.domain.OfflineAlertSetting
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.EmailAddresses
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A site and who hears of its devices; null when no one does. */
internal data class SiteOfflineAlerts(
    val site: SiteDetails,
    val setting: OfflineAlertSetting?,
)

/** Who hears when a site's device stays offline in its working hours (REQ-CONN-012, ADR-121); the lab admin's. */
@Service
internal class OfflineAlertSettings(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val alerts: OfflineAlertRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Each open site the staff member sees devices at, by code. */
    @Transactional(readOnly = true)
    fun all(): List<SiteOfflineAlerts> {
        policy.require(ConnectPermissions.VIEW_DEVICES, Purpose.CARE)
        val settings = alerts.settings()
        return sites
            .all()
            .filter { it.open && policy.allows(ConnectPermissions.VIEW_DEVICES, it.id) }
            .map { SiteOfflineAlerts(it, settings[it.id]) }
    }

    /** Sets [setting] for [siteId], or turns its alerts off with null. */
    @Transactional
    fun set(
        siteId: SiteId,
        setting: OfflineAlertSetting?,
    ): SiteOfflineAlerts {
        entitlements.require(ConnectFeatures.DEVICES)
        policy.require(ConnectPermissions.MANAGE_OFFLINE_ALERTS, Purpose.CARE)
        val site =
            sites.find(siteId)?.takeIf { it.open && policy.allows(ConnectPermissions.MANAGE_OFFLINE_ALERTS, it.id) }
                ?: throw ResourceNotFound("site")
        val kept = setting?.let { it.copy(email = EmailAddresses.parse(it.email) ?: throw InvalidOfflineAlerts()) }
        if (kept == alerts.setting(site.id)) return SiteOfflineAlerts(site, kept)
        alerts.set(site.id, kept, clock.nowMicros(), checkNotNull(ActorContext.current().userId) { "Staff set who is alerted" })
        auditLog.record(
            AuditEntry("connect.offline-alerts.changed", ENTITY, site.id.value, Purpose.CARE, detail = mapOf("on" to (kept != null))),
        )
        return SiteOfflineAlerts(site, kept)
    }

    private companion object {
        const val ENTITY = "connect.offline-alert-setting"
    }
}
