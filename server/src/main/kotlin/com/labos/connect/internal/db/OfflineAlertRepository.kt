package com.labos.connect.internal.db

import com.labos.connect.internal.db.jooq.Tables.DEVICE
import com.labos.connect.internal.db.jooq.Tables.DEVICE_OFFLINE_ALERT
import com.labos.connect.internal.db.jooq.Tables.OFFLINE_ALERT_SETTING
import com.labos.connect.internal.db.jooq.tables.records.OfflineAlertSettingRecord
import com.labos.connect.internal.domain.OfflineAlertSetting
import com.labos.connect.internal.domain.WorkingHours
import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.DayOfWeek
import java.time.Instant
import java.util.UUID

/** The current lab's offline-alert settings and the alerts sent (ADR-121). Row-level security limits every query to that lab. */
@Repository
internal class OfflineAlertRepository(
    private val dsl: DSLContext,
) {
    fun setting(site: SiteId): OfflineAlertSetting? =
        dsl
            .selectFrom(OFFLINE_ALERT_SETTING)
            .where(OFFLINE_ALERT_SETTING.SITE_ID.eq(site.value))
            .fetchOne()
            ?.let(::toSetting)

    /** Each site that alerts someone, with whom and when. */
    fun settings(): Map<SiteId, OfflineAlertSetting> =
        dsl
            .selectFrom(OFFLINE_ALERT_SETTING)
            .fetch()
            .mapNotNull { row -> toSetting(row)?.let { SiteId(row.siteId) to it } }
            .toMap()

    /** Keeps [setting] for [site]; null turns its alerts off. */
    fun set(
        site: SiteId,
        setting: OfflineAlertSetting?,
        at: Instant,
        by: UserId,
    ) {
        val row = dsl.newRecord(OFFLINE_ALERT_SETTING)
        row.siteId = site.value
        row.tenantId = TenantContext.current().value
        row.email = setting?.email
        row.days =
            setting
                ?.hours
                ?.days
                ?.map { it.value.toShort() }
                ?.sorted()
                ?.toTypedArray()
        row.opensAt = setting?.hours?.opens
        row.closesAt = setting?.hours?.closes
        row.updatedAt = at.atUtc()
        row.updatedBy = by.value
        val changed = row.intoMap().filterKeys { it !in setOf(OFFLINE_ALERT_SETTING.SITE_ID.name, OFFLINE_ALERT_SETTING.TENANT_ID.name) }
        dsl
            .insertInto(OFFLINE_ALERT_SETTING)
            .set(row)
            .onConflict(OFFLINE_ALERT_SETTING.SITE_ID)
            .doUpdate()
            .set(changed)
            .execute()
    }

    /** Whether the lab was told of [device] having been quiet since [lastSeenAt]. */
    fun alerted(
        device: DeviceId,
        lastSeenAt: Instant,
    ): Boolean =
        dsl.fetchExists(
            DEVICE_OFFLINE_ALERT,
            DEVICE_OFFLINE_ALERT.DEVICE_ID.eq(device.value),
            DEVICE_OFFLINE_ALERT.LAST_SEEN_AT.eq(lastSeenAt.atUtc()),
        )

    /** When the lab was told of each of [devices] that has been quiet since. */
    fun alertedAt(devices: Collection<DeviceId>): Map<DeviceId, Instant> =
        dsl
            .select(DEVICE_OFFLINE_ALERT.DEVICE_ID, DEVICE_OFFLINE_ALERT.ALERTED_AT)
            .from(DEVICE_OFFLINE_ALERT)
            .join(DEVICE)
            .on(DEVICE.ID.eq(DEVICE_OFFLINE_ALERT.DEVICE_ID), DEVICE.LAST_SEEN_AT.eq(DEVICE_OFFLINE_ALERT.LAST_SEEN_AT))
            .where(DEVICE_OFFLINE_ALERT.DEVICE_ID.`in`(devices.map { it.value }))
            .fetch()
            .associate { DeviceId(checkNotNull(it.value1())) to checkNotNull(it.value2()).toInstant() }

    fun insert(
        id: UUID,
        device: DeviceId,
        lastSeenAt: Instant,
        alertedAt: Instant,
        message: UUID,
    ) {
        dsl
            .insertInto(DEVICE_OFFLINE_ALERT)
            .set(DEVICE_OFFLINE_ALERT.ID, id)
            .set(DEVICE_OFFLINE_ALERT.TENANT_ID, TenantContext.current().value)
            .set(DEVICE_OFFLINE_ALERT.DEVICE_ID, device.value)
            .set(DEVICE_OFFLINE_ALERT.LAST_SEEN_AT, lastSeenAt.atUtc())
            .set(DEVICE_OFFLINE_ALERT.ALERTED_AT, alertedAt.atUtc())
            .set(DEVICE_OFFLINE_ALERT.MESSAGE_ID, message)
            .execute()
    }

    private fun toSetting(record: OfflineAlertSettingRecord): OfflineAlertSetting? {
        // The table keeps all four or none.
        val email = record.email ?: return null
        val days = record.days ?: return null
        val opens = record.opensAt ?: return null
        val closes = record.closesAt ?: return null
        return OfflineAlertSetting(email, WorkingHours(days.filterNotNull().map { DayOfWeek.of(it.toInt()) }.toSet(), opens, closes))
    }
}
