package com.labos.identity.internal.app

import com.labos.identity.internal.domain.MatchingRules
import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * The identity module's settings, under `labos.identity`. The matching rules are versioned
 * configuration (plan §6.1 principle 10): application.yaml holds every value, and a change to any
 * of them comes with a new version.
 */
@ConfigurationProperties("labos.identity")
data class IdentityProperties(
    val matching: MatchingRules,
)
