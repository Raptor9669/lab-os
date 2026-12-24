package com.labos.connect.internal.web

import com.labos.connect.internal.ConnectPermissions
import com.labos.connect.internal.app.OfflineAlertSettings
import com.labos.connect.internal.app.SiteOfflineAlerts
import com.labos.connect.internal.domain.OfflineAlertSetting
import com.labos.connect.internal.domain.WorkingHours
import com.labos.connect.internal.web.api.OfflineAlertsApi
import com.labos.connect.internal.web.api.model.OfflineAlertList
import com.labos.connect.internal.web.api.model.OfflineAlertUpdate
import com.labos.connect.internal.web.api.model.Weekday
import com.labos.platform.Requires
import com.labos.platform.SiteId
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.UUID
import com.labos.connect.internal.web.api.model.OfflineAlertSetting as OfflineAlertSettingView
import com.labos.connect.internal.web.api.model.SiteOfflineAlerts as SiteOfflineAlertsView

/** Who hears of each site's offline devices (contract: contracts/openapi/connect/connect.yaml, ADR-121). */
@RestController
internal class OfflineAlertController(
    private val settings: OfflineAlertSettings,
) : OfflineAlertsApi {
    @Requires(ConnectPermissions.VIEW_DEVICES)
    override fun listOfflineAlerts(): ResponseEntity<OfflineAlertList> =
        ResponseEntity.ok(OfflineAlertList(settings.all().map { it.toView() }))

    @Requires(ConnectPermissions.MANAGE_OFFLINE_ALERTS)
    override fun setOfflineAlerts(
        siteId: UUID,
        offlineAlertUpdate: OfflineAlertUpdate,
    ): ResponseEntity<SiteOfflineAlertsView> =
        ResponseEntity.ok(settings.set(SiteId(siteId), offlineAlertUpdate.alert?.toDomain()).toView())
}

private fun OfflineAlertSettingView.toDomain(): OfflineAlertSetting =
    OfflineAlertSetting(
        email,
        WorkingHours(days.map { DayOfWeek.of(it.ordinal + 1) }.toSet(), LocalTime.parse(opensAt), LocalTime.parse(closesAt)),
    )

private fun SiteOfflineAlerts.toView(): SiteOfflineAlertsView =
    SiteOfflineAlertsView(
        site = site.toView(),
        alert =
            setting?.let {
                OfflineAlertSettingView(
                    email = it.email,
                    days =
                        it.hours.days
                            .sorted()
                            .map { day -> Weekday.entries[day.ordinal] },
                    opensAt = it.hours.opens.toString(),
                    closesAt = it.hours.closes.toString(),
                )
            },
    )
