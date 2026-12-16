package com.labos.platform.internal.rulepacks

import com.labos.platform.Department
import com.labos.platform.EstablishmentRegistration
import com.labos.platform.PresenceRule
import com.labos.platform.RegistrationDocument
import com.labos.platform.RulePack
import com.labos.platform.SignatoryRules
import com.labos.platform.Subject
import java.security.MessageDigest
import java.util.HexFormat

/**
 * One published version of a rule-pack, as its file says it (ADR-045): only what it sets itself,
 * not what it takes from the pack it [extends]. A published version never changes; [contentHash] is
 * how the server notices one that did.
 */
internal data class RulePackVersion(
    val id: String,
    val version: String,
    val name: String,
    /** The pack version it starts from, as `id/version`, or null for the national pack. */
    val extends: String?,
    /** The ISO 3166-2:IN codes of the states whose sites follow it. */
    val states: Set<String>,
    /** Where each of its rules comes from. */
    val sources: List<String>,
    val establishmentRegistration: EstablishmentRegistration?,
    val signatories: SignatoryRules? = null,
) {
    val key: String get() = "$id/$version"

    /**
     * A hash of everything the version says. A field added after versions were published joins the
     * hash only when the version sets it, so the hash of every earlier version stays the same.
     */
    fun contentHash(): String {
        val registration =
            establishmentRegistration?.let { registration ->
                "${registration.law}|${registration.label}|${registration.showOn.map { it.code }.sorted().joinToString(",")}"
            }
        val signatoryRules =
            signatories?.departmentsBySubject?.entries?.sortedBy { it.key.code }?.joinToString(";") { (subject, departments) ->
                "${subject.code}:${departments.map { it.code }.sorted().joinToString(",")}"
            }
        // Joins the hash only when set, as presence came after versions were published (ADR-049).
        val presence = signatories?.presence?.let { "presence=${it.code}" }
        val content =
            listOfNotNull(
                "id=$id",
                "version=$version",
                "name=$name",
                "extends=${extends.orEmpty()}",
                "states=${states.sorted().joinToString(",")}",
                "sources=${sources.joinToString("\u001f")}",
                "establishmentRegistration=${registration.orEmpty()}",
                signatoryRules?.let { "signatories=$it" },
                presence,
            ).joinToString("\n")
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.toByteArray()))
    }
}

/**
 * Every published rule-pack version (implementation guide §5.7, ADR-045). It refuses a set of
 * versions a site couldn't follow without doubt: exactly one national pack, which extends nothing
 * and names no state; every other version extending a version that exists; and no state named by
 * the newest version of two packs.
 */
internal class RulePackCatalogue(
    val versions: List<RulePackVersion>,
) {
    private val byKey: Map<String, RulePackVersion> = versions.associateBy { it.key }

    /** The newest version of each pack, by pack. */
    private val newest: Map<String, RulePackVersion> =
        versions.groupBy { it.id }.mapValues { (_, all) -> all.maxWith(compareBy(VersionOrder) { it.version }) }

    private val national: RulePackVersion

    private val byState: Map<String, RulePackVersion>

    init {
        val mistakes = mutableListOf<String>()
        versions.groupBy { it.key }.filterValues { it.size > 1 }.keys.forEach { mistakes += "$it is published twice" }
        versions.filter { it.extends != null && it.extends !in byKey }.forEach {
            mistakes +=
                "${it.key} extends ${it.extends}, which isn't published"
        }
        versions.filter { it.extends != null && byKey[it.extends]?.extends != null }.forEach {
            mistakes += "${it.key} extends ${it.extends}, which isn't the national pack"
        }
        val roots = versions.filter { it.extends == null }
        if (roots.map { it.id }.distinct().size != 1) mistakes += "Exactly one pack extends nothing: the national pack"
        roots.filter { it.states.isNotEmpty() }.forEach { mistakes += "${it.key} is the national pack, which names no state" }
        versions.filter { it.extends != null && it.states.isEmpty() }.forEach { mistakes += "${it.key} names no state" }
        newest.values
            .flatMap { pack -> pack.states.map { it to pack.id } }
            .groupBy({ it.first }, { it.second })
            .filterValues { it.size > 1 }
            .forEach { (state, packs) -> mistakes += "$state is named by more than one pack: ${packs.sorted().joinToString()}" }
        require(mistakes.isEmpty()) { "The rule-packs can't be used:\n" + mistakes.joinToString("\n") }

        national = newest.getValue(roots.first().id)
        byState = newest.values.flatMap { pack -> pack.states.map { it to pack } }.toMap()
    }

    /** The newest version of the pack for [stateCode], or of the national pack for a state that has none. */
    fun forState(stateCode: String): RulePack = effective(byState[stateCode] ?: national)

    /** [version] with what it takes from the pack it extends. */
    fun effective(version: RulePackVersion): RulePack {
        val base = version.extends?.let(byKey::getValue)
        return RulePack(
            id = version.id,
            version = version.version,
            name = version.name,
            establishmentRegistration = version.establishmentRegistration ?: base?.establishmentRegistration,
            signatories = version.signatories ?: base?.signatories,
        )
    }

    /** Orders `2027.1` before `2027.2` before `2028.1`, as numbers, not text. */
    private object VersionOrder : Comparator<String> {
        override fun compare(
            a: String,
            b: String,
        ): Int = compareValuesBy(a, b, { it.substringBefore('.').toInt() }, { it.substringAfter('.').toInt() })
    }

    companion object {
        val ID = Regex("^in-[a-z0-9]+(-[a-z0-9]+)*$")
        val VERSION = Regex("^[0-9]{4}\\.[0-9]{1,3}$")
        val STATE = Regex("^IN-[A-Z]{2}$")

        /** The documents a registration may be shown on, by their codes in the files. */
        fun documents(codes: List<String>): Set<RegistrationDocument> =
            codes.map { code ->
                requireNotNull(RegistrationDocument.fromCode(code)) { "$code is no document a registration is shown on" }
            }.toSet()

        /** The departments each subject's signatories sign for, and the presence rule, by their codes in the files. */
        fun signatoryRules(
            subjects: Map<String, List<String>>,
            presence: String? = null,
        ): SignatoryRules =
            SignatoryRules(
                subjects.entries.associate { (subject, departments) ->
                    requireNotNull(Subject.fromCode(subject)) { "$subject is no subject" } to
                        departments.map { requireNotNull(Department.fromCode(it)) { "$it is no department" } }.toSet()
                },
                presence?.let { requireNotNull(PresenceRule.fromCode(it)) { "$it is no presence rule" } },
            )
    }
}
