package com.labos.reporting.internal.app

import com.labos.platform.FieldError
import com.labos.reporting.internal.domain.DeliverySettings
import com.labos.reporting.internal.domain.InvalidDeliverySettings
import com.labos.reporting.internal.domain.QuietHours
import java.time.LocalTime

/** The delivery settings as the lab admin gives them; times are `HH:mm`, as the contract has checked. */
internal data class DeliverySettingsForm(
    val automatic: Boolean,
    val linkDays: Int,
    val holdForDues: Boolean,
    val quietFrom: String?,
    val quietUntil: String?,
    val resultsOnPage: Boolean = false,
) {
    /** What it asks for, as version [version]. Throws [InvalidDeliverySettings] when that can't be kept. */
    fun settings(version: Int): DeliverySettings {
        val errors =
            buildList {
                if (linkDays !in DeliverySettings.LINK_DAYS) add(FieldError("linkDays", "OutOfRange"))
                if (quietFrom != null && quietFrom == quietUntil) add(FieldError("quietHours.until", "Invalid"))
            }
        if (errors.isNotEmpty()) throw InvalidDeliverySettings(errors)
        val quiet =
            if (quietFrom != null &&
                quietUntil != null
            ) {
                QuietHours(LocalTime.parse(quietFrom), LocalTime.parse(quietUntil))
            } else {
                null
            }
        return DeliverySettings(automatic, linkDays, version, holdForDues, quiet, resultsOnPage)
    }
}
