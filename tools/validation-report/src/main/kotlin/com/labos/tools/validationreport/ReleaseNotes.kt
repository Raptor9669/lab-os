package com.labos.tools.validationreport

import tools.jackson.core.JacksonException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.readValue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isRegularFile

/** An open defect the release ships with (guide §13.5). */
data class Defect(
    val id: String,
    val title: String,
    val risk: Risk,
    val requirements: List<String>,
    val workaround: String,
)

/** A change that affects results or reports and ships switched off for each lab (plan §12.4). */
data class SwitchedOff(
    val title: String,
    val entitlement: String,
    val requirements: List<String>,
    val review: String,
)

/** What `docs/validation/release.yaml` says about the release, with every problem found in it. */
data class ReleaseNotes(
    val defects: List<Defect>,
    val switchedOff: List<SwitchedOff>,
    val problems: List<String>,
) {
    /** Every requirement the notes name. */
    val requirements: Set<String> get() = (defects.flatMap { it.requirements } + switchedOff.flatMap { it.requirements }).toSet()
}

/** Reads `docs/validation/release.yaml` (ADR-095), reporting every problem rather than the first. */
object ReleaseNotesReader {
    private val DEFECT_ID = Regex("""^DEF-\d{3}$""")
    private val ENTITLEMENT = Regex("""^[a-z]+(\.[a-z][a-z0-9-]*)+$""")
    private val mapper =
        YAMLMapper
            .builder()
            .addModule(kotlinModule())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()

    fun read(file: Path): ReleaseNotes {
        if (!file.isRegularFile()) return invalid("The release notes $file don't exist")
        val notes =
            try {
                Files.newBufferedReader(file).use { mapper.readValue<Notes>(it) }
            } catch (e: JacksonException) {
                return invalid("${file.fileName} can't be read: ${e.originalMessage}")
            }
        val problems = mutableListOf<String>()
        val defects =
            notes.defects.orEmpty().mapIndexedNotNull { index, entry ->
                val found = entry.problems()
                found.forEach { problems += "${file.fileName}: defect ${entry.id ?: index + 1} $it" }
                entry.takeIf { found.isEmpty() }?.toDefect()
            }
        defects.groupBy { it.id }.filterValues { it.size > 1 }.keys.forEach { problems += "${file.fileName}: $it is listed more than once" }
        val switchedOff =
            notes.switchedOff.orEmpty().mapIndexedNotNull { index, entry ->
                val found = entry.problems()
                found.forEach { problems += "${file.fileName}: switched-off change ${index + 1} $it" }
                entry.takeIf { found.isEmpty() }?.toSwitchedOff()
            }
        return ReleaseNotes(defects, switchedOff, problems)
    }

    private fun invalid(problem: String) = ReleaseNotes(emptyList(), emptyList(), listOf(problem))

    private data class Notes(
        val defects: List<DefectEntry>? = null,
        val switchedOff: List<SwitchedOffEntry>? = null,
    )

    private data class DefectEntry(
        val id: String? = null,
        val title: String? = null,
        val risk: String? = null,
        val requirements: List<String>? = null,
        val workaround: String? = null,
    ) {
        fun problems(): List<String> =
            buildList {
                if (id == null || !DEFECT_ID.matches(id)) add("needs an id like DEF-001")
                if (title.isNullOrBlank()) add("has no title")
                if (risk() == null) add("needs a risk of low, medium or high")
                if (requirements.isNullOrEmpty()) add("names no requirement")
                if (workaround.isNullOrBlank()) add("has no workaround")
            }

        fun risk(): Risk? = Risk.entries.firstOrNull { it.name.lowercase() == risk }

        fun toDefect() =
            Defect(
                id = checkNotNull(id),
                title = checkNotNull(title).trim(),
                risk = checkNotNull(risk()),
                requirements = checkNotNull(requirements),
                workaround = checkNotNull(workaround).trim(),
            )
    }

    private data class SwitchedOffEntry(
        val title: String? = null,
        val entitlement: String? = null,
        val requirements: List<String>? = null,
        val review: String? = null,
    ) {
        fun problems(): List<String> =
            buildList {
                if (title.isNullOrBlank()) add("has no title")
                if (entitlement == null || !ENTITLEMENT.matches(entitlement)) add("needs an entitlement like results.new-formula")
                if (requirements.isNullOrEmpty()) add("names no requirement")
                if (review.isNullOrBlank()) add("says nothing to review")
            }

        fun toSwitchedOff() =
            SwitchedOff(
                title = checkNotNull(title).trim(),
                entitlement = checkNotNull(entitlement),
                requirements = checkNotNull(requirements),
                review = checkNotNull(review).trim(),
            )
    }
}
