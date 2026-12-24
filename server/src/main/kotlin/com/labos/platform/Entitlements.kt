package com.labos.platform

/**
 * What the current lab's plan lets it use: the features it includes and the limits it sets
 * (implementation guide §9.4, §22.4; ADR-008). `saas` implements it from the lab's subscription
 * and any overrides on it.
 *
 * No code checks a plan's name: it asks this for a feature or a limit. Compliance features are
 * never behind an entitlement (plan §5.2), so a module declares a feature only for something some
 * plans leave out. Asking about a feature or limit no module declares is a programming error.
 */
interface Entitlements {
    /** Whether the current lab's plan includes [feature]. */
    fun includes(feature: String): Boolean

    /** Throws [FeatureNotIncluded] unless the current lab's plan includes [feature]. */
    fun require(feature: String)

    /**
     * Throws [FeatureNotIncluded] unless the current lab's plan includes [feature], or once did: what a lab
     * recorded while it paid for a feature stays readable (plan §5.2, ADR-152). For a use case that only reads.
     */
    fun requireReadable(feature: String)

    /** The current lab's [limit], or null when its plan sets none. */
    fun limitOf(limit: String): Long?

    /**
     * Throws [PlanLimitReached] unless [adding] more fit under the current lab's [limit], given
     * the [inUse] the calling module counted in its own data.
     */
    fun requireRoom(
        limit: String,
        inUse: Long,
        adding: Long = 1,
    )

    /** Every feature the current lab's plan includes, and every declared limit, for the staff web. */
    fun current(): TenantEntitlements
}

data class TenantEntitlements(
    val features: Set<String>,
    /** Every declared limit, null where the plan sets none. */
    val limits: Map<String, Long?>,
    /** The features the plan leaves out now but the lab once had, whose records it still reads (ADR-152). */
    val readOnly: Set<String> = emptySet(),
)

/** A feature some plans include and others leave out (plan §5.3). */
data class FeatureDefinition(
    /** `<module>.<feature>`, for example `identity.patients`. */
    val key: String,
    val description: String,
    /**
     * For a compliance feature, the feature every lab that has it also has this one, whatever version of
     * its plan the lab is on (REQ-SAAS-005, ADR-146): what a lab needs to stay legal is in every plan that
     * lets it do the work. Named by its key, as it may belong to a module above.
     */
    val comesWith: String? = null,
) {
    init {
        requireEntitlementKey(key)
        comesWith?.let(::requireEntitlementKey)
    }
}

/** A limit plans set on something the declaring module counts (plan §5.2), such as its users. */
data class LimitDefinition(
    /** `<module>.<thing>`, for example `platform.users`. */
    val key: String,
    val description: String,
) {
    init {
        requireEntitlementKey(key)
    }
}

/**
 * The features and limits one module declares. Each module that has any declares a bean of this
 * type, so `saas` knows them all without depending on the modules above it (guide §5.1), and
 * refuses a plan that names anything else.
 */
data class EntitlementSet(
    val module: String,
    val features: List<FeatureDefinition> = emptyList(),
    val limits: List<LimitDefinition> = emptyList(),
) {
    init {
        (features.map { it.key } + limits.map { it.key }).forEach { key ->
            require(key.substringBefore('.') == module) { "Entitlement $key doesn't belong to module $module" }
        }
    }
}

private val ENTITLEMENT_KEY = Regex("^[a-z][a-z0-9]*\\.[a-z][a-z0-9-]*$")

private fun requireEntitlementKey(key: String) {
    require(ENTITLEMENT_KEY.matches(key)) { "Features and limits are <module>.<name>: $key" }
}
