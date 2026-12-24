package com.labos.tools.validationreport

import tools.jackson.core.JacksonException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.exc.UnrecognizedPropertyException
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.readValue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension

enum class Risk { LOW, MEDIUM, HIGH }

enum class Verification { AUTOMATED, MANUAL, INSPECTION }

/** One entry of the requirement registry (implementation guide §13.1). */
data class Requirement(
    val id: String,
    val title: String,
    val statement: String,
    val source: List<String>,
    val risk: Risk,
    val verify: Verification,
)

/** The registry as read, with every problem found in it. */
data class Registry(
    val requirements: List<Requirement>,
    val problems: List<String>,
)

/**
 * Reads `docs/requirements/<area>.yaml`. It reports every problem rather than stopping at the
 * first, so one run shows an author everything to fix.
 */
object RegistryReader {
    /** The area codes of implementation guide §13.1. */
    val AREAS: Set<String> =
        "PLAT SAAS INTG CONN IDEN CONS CATL PRIC ORDR BILL SPEC INST QUAL RSLT REPT ANLY STAT SEC PRIV PERF OPS".split(' ').toSet()

    private val ID = Regex("""^REQ-([A-Z]+)-\d{3}$""")
    private const val FIELDS = "id, title, statement, source, risk and verify"
    private val mapper =
        YAMLMapper
            .builder()
            .addModule(kotlinModule())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()

    fun read(directory: Path): Registry {
        if (!directory.isDirectory()) return Registry(emptyList(), listOf("The registry folder $directory doesn't exist"))
        val files = directory.listDirectoryEntries().filter { it.extension == "yaml" }.sortedBy { it.name }
        if (files.isEmpty()) return Registry(emptyList(), listOf("The registry folder $directory has no .yaml files"))

        val problems = mutableListOf<String>()
        val requirements = files.flatMap { read(it, problems) }
        requirements
            .groupBy { it.id }
            .filterValues { it.size > 1 }
            .keys
            .forEach { problems += "$it is defined more than once" }
        return Registry(requirements.sortedBy { it.id }, problems)
    }

    private fun read(
        file: Path,
        problems: MutableList<String>,
    ): List<Requirement> {
        val area = file.nameWithoutExtension.uppercase()
        if (area !in AREAS) {
            problems += "${file.name}: '${file.nameWithoutExtension}' is not an area code (guide §13.1)"
            return emptyList()
        }
        val entries =
            try {
                Files.newBufferedReader(file).use { mapper.readValue<List<Entry>?>(it) }.orEmpty()
            } catch (e: UnrecognizedPropertyException) {
                problems += "${file.name}: line ${e.location?.lineNr} has the unknown field '${e.propertyName}'; expected $FIELDS"
                return emptyList()
            } catch (e: JacksonException) {
                problems += "${file.name}: line ${e.location?.lineNr} can't be read: ${e.originalMessage}"
                return emptyList()
            }
        return entries.mapIndexedNotNull { index, entry ->
            val found = entry.problemsIn(area)
            found.forEach { problems += "${file.name}: ${entry.id ?: "entry ${index + 1}"} $it" }
            entry.takeIf { found.isEmpty() }?.toRequirement()
        }
    }

    private inline fun <reified E : Enum<E>> enumOf(value: String?): E? = enumValues<E>().firstOrNull { it.name.lowercase() == value }

    /** An entry as written, before it is checked. */
    private data class Entry(
        val id: String? = null,
        val title: String? = null,
        val statement: String? = null,
        val source: List<String>? = null,
        val risk: String? = null,
        val verify: String? = null,
    ) {
        /** What is wrong with this entry in [area]'s file; empty when nothing is. */
        fun problemsIn(area: String): List<String> =
            buildList {
                val idArea = id?.let { ID.matchEntire(it)?.groupValues?.get(1) }
                when {
                    id == null -> add("has no id")
                    idArea == null -> add("is not an ID like REQ-$area-001")
                    idArea != area -> add("belongs in ${idArea.lowercase()}.yaml")
                }
                if (title.isNullOrBlank()) add("has no title")
                if (statement.isNullOrBlank()) add("has no statement")
                if (source.isNullOrEmpty() || source.any { it.isBlank() }) add("names no source")
                if (enumOf<Risk>(risk) == null) add(choiceProblem("risk", risk, "low, medium or high"))
                if (enumOf<Verification>(verify) == null) add(choiceProblem("verify", verify, "automated, manual or inspection"))
            }

        private fun choiceProblem(
            field: String,
            value: String?,
            choices: String,
        ): String = if (value == null) "has no $field; expected $choices" else "has $field '$value'; expected $choices"

        /** The requirement, once [problemsIn] has found nothing wrong. */
        fun toRequirement(): Requirement =
            Requirement(
                id = checkNotNull(id),
                title = checkNotNull(title).trim(),
                statement = checkNotNull(statement).trim(),
                source = checkNotNull(source),
                risk = checkNotNull(enumOf<Risk>(risk)),
                verify = checkNotNull(enumOf<Verification>(verify)),
            )
    }
}
