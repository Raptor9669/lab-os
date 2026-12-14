package com.labos.consent.internal.app

import com.labos.consent.internal.domain.RightsRequestType
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * How long the lab takes to answer each type of rights request, and how long before its deadline
 * a request is escalated as due soon (ADR-033). The lab publishes the same periods on the privacy
 * page. A grievance's period can't exceed ninety days (DPDP Rule 14(3)).
 */
@ConfigurationProperties("labos.consent.rights-requests")
internal data class RightsRequestProperties(
    /** The period for each type, by its code, such as `grievance`; a type not named takes [defaultPeriod]. */
    val responsePeriods: Map<String, Duration> = emptyMap(),
    val defaultPeriod: Duration = Duration.ofDays(DEFAULT_DAYS),
    val escalationLead: Duration = Duration.ofDays(LEAD_DAYS),
) {
    init {
        val unknown = responsePeriods.keys - RightsRequestType.entries.map { it.code }.toSet()
        require(unknown.isEmpty()) { "labos.consent.rights-requests.response-periods names unknown types $unknown" }
        RightsRequestType.entries.forEach { type ->
            val period = periodFor(type)
            require(period > escalationLead) { "The period for ${type.code} requests must be longer than the escalation lead" }
        }
        require(periodFor(RightsRequestType.GRIEVANCE) <= MAX_GRIEVANCE_PERIOD) {
            "A grievance must be answered within ninety days at most (DPDP Rule 14(3))"
        }
    }

    fun periodFor(type: RightsRequestType): Duration = responsePeriods[type.code] ?: defaultPeriod

    private companion object {
        const val DEFAULT_DAYS = 30L
        const val LEAD_DAYS = 7L
        val MAX_GRIEVANCE_PERIOD: Duration = Duration.ofDays(90)
    }
}
