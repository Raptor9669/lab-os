package com.labos.saas.internal.domain

import com.labos.platform.EntitlementSet
import java.security.MessageDigest
import java.time.LocalDate
import java.util.HexFormat

/**
 * One version of a plan: the features it includes and the limits it sets (plan §5.2, §5.3). A
 * published version never changes; [contentHash] is how the server notices one that did.
 */
internal data class PlanVersion(
    val plan: String,
    val version: Int,
    val tier: Int,
    val publishedOn: LocalDate,
    val features: Set<String>,
    /** The limits it sets, null where it sets none. */
    val limits: Map<String, Long?>,
) {
    init {
        require(PLAN_CODE.matches(plan)) { "Plan codes are lower-case words joined by hyphens: $plan" }
        require(version > 0) { "Plan $plan has version $version; versions start at 1" }
        require(tier > 0) { "Plan $plan has tier $tier; tiers start at 1" }
        require(limits.values.all { it == null || it >= 0 }) { "Plan $plan version $version sets a negative limit" }
    }

    /** The version's [limit]: what it sets, null for none, or zero when it doesn't mention it. */
    fun limitOf(limit: String): Long? = if (limit in limits) limits[limit] else 0L

    /** SHA-256 of everything above, in a fixed order, as hex. */
    fun contentHash(): String {
        val content =
            listOf(
                "plan=$plan",
                "version=$version",
                "tier=$tier",
                "published=$publishedOn",
                "features=${features.sorted().joinToString(",")}",
                "limits=${limits.toSortedMap().entries.joinToString(",") { (key, value) -> "$key=${value ?: UNLIMITED}" }}",
            ).joinToString("\n")
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.toByteArray()))
    }

    companion object {
        const val UNLIMITED = "unlimited"
        private val PLAN_CODE = Regex("^[a-z][a-z0-9]*(-[a-z0-9]+)*$")
    }
}

/** Every feature and limit the modules declare (their `EntitlementSet` beans). */
internal class DeclaredEntitlements(
    sets: List<EntitlementSet>,
) {
    val features: Set<String> = sets.flatMap { set -> set.features.map { it.key } }.toSet()
    val limits: Set<String> = sets.flatMap { set -> set.limits.map { it.key } }.toSet()

    init {
        val keys = sets.flatMap { set -> set.features.map { it.key } + set.limits.map { it.key } }
        val repeated = keys.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        check(repeated.isEmpty()) { "Features and limits declared more than once: ${repeated.sorted()}" }
    }

    fun requireFeature(feature: String) {
        require(feature in features) { "No module declares the feature $feature; declare it in an EntitlementSet" }
    }

    fun requireLimit(limit: String) {
        require(limit in limits) { "No module declares the limit $limit; declare it in an EntitlementSet" }
    }
}

/**
 * Every published plan version (plan §5.2), checked against what the modules declare. A plan
 * names only declared features and limits, each plan has its own tier, and the latest version of
 * each plan sets every declared limit, so that any lab can be moved to it.
 */
internal class PlanCatalogue(
    val versions: List<PlanVersion>,
    declared: DeclaredEntitlements,
) {
    private val byVersion = versions.associateBy { it.plan to it.version }
    private val latest = versions.groupBy { it.plan }.mapValues { (_, all) -> all.maxBy { it.version } }

    init {
        val mistakes = mistakesIn(declared)
        check(mistakes.isEmpty()) { "The plan catalogue is invalid:\n" + mistakes.joinToString("\n") }
    }

    val plans: Set<String> get() = latest.keys

    /** A version a subscription refers to. The catalogue keeps every version ever published. */
    fun version(
        plan: String,
        version: Int,
    ): PlanVersion = checkNotNull(byVersion[plan to version]) { "The plan catalogue has no $plan version $version" }

    /** The version labs are put on when they move to [plan]. */
    fun latest(plan: String): PlanVersion = latest[plan] ?: throw UnknownPlan(plan)

    private fun mistakesIn(declared: DeclaredEntitlements): List<String> =
        buildList {
            versions.groupingBy { it.plan to it.version }.eachCount().filterValues { it > 1 }.keys.forEach { (plan, version) ->
                add("$plan version $version appears more than once")
            }
            versions.groupBy { it.plan }.forEach { (plan, all) ->
                if (all.map { it.tier }.distinct().size > 1) add("$plan's versions have different tiers")
            }
            latest.values.groupBy { it.tier }.filterValues { it.size > 1 }.forEach { (tier, same) ->
                add("${same.map { it.plan }.sorted()} share tier $tier")
            }
            versions.forEach { version ->
                (version.features - declared.features).sorted().forEach { add("${version.label} names the undeclared feature $it") }
                (version.limits.keys - declared.limits).sorted().forEach { add("${version.label} names the undeclared limit $it") }
            }
            latest.values.forEach { version ->
                (declared.limits - version.limits.keys).sorted().forEach { add("${version.label}, the latest, doesn't set the limit $it") }
            }
        }

    private val PlanVersion.label: String get() = "$plan version $version"
}
