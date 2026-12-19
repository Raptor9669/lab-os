package com.labos.tools.validationreport

import com.labos.testkit.RequirementResult
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.readValue
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneId
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeText
import kotlin.system.exitProcess

/**
 * Builds the traceability matrix (implementation guide §13.5) and, given a release, the validation
 * pack (ADR-095).
 *
 * `--registry <dir> --output <dir> [--results <dir>]...` reads the requirement registry and the
 * folders of requirement results the tests wrote, and writes `traceability.md`.
 *
 * Add `--release <version> --commit <sha> --journeys <dir> --notes <file>`, and optionally
 * `--previous-registry <dir> --built-on <yyyy-mm-dd> --draft true --go-live true`, to write
 * `validation-pack.html` as well. Either exits with status 1 when its evidence has problems.
 */
fun main(args: Array<String>) {
    val options = Options.parse(args)
    val registry = RegistryReader.read(options.registry)
    val tests = ResultsReader.read(options.results)
    val traceability = Traceability(registry, tests)

    Files.createDirectories(options.output)
    val report = options.output.resolve("traceability.md")
    report.writeText(MarkdownReport.render(traceability))
    fail(traceability.problems, "The traceability matrix has problems (see $report):")
    println("Traceability matrix: ${traceability.rows.size} requirements, written to $report")

    val release = options.release ?: return
    val pack =
        Pack(
            release = release,
            registry = registry,
            tests = tests,
            journeys = JourneysReader.read(checkNotNull(options.journeys)),
            notes = ReleaseNotesReader.read(checkNotNull(options.notes)),
            changes = Changes.between(options.previousRegistry?.let { RegistryReader.read(it).requirements }, registry.requirements),
        )
    fail(pack.problems, "The validation pack can't be built:")
    val page = options.output.resolve("validation-pack.html")
    page.writeText(HtmlPack.render(pack))
    println("Validation pack for ${release.version}${if (release.draft) " (draft)" else ""}, written to $page")
}

private fun fail(
    problems: List<String>,
    heading: String,
) {
    if (problems.isEmpty()) return
    System.err.println(heading)
    problems.forEach { System.err.println("  - $it") }
    exitProcess(1)
}

/** The requirement results the tests wrote (libs/testkit's RequirementResultsListener, and the journeys' reporter). */
object ResultsReader {
    private val mapper = JsonMapper.builder().addModule(kotlinModule()).build()

    /** Every result in the `requirements-*.json` files of [directories]; a folder that doesn't exist holds none. */
    fun read(directories: List<Path>): List<RequirementResult> =
        directories
            .filter { it.isDirectory() }
            .flatMap { directory -> directory.listDirectoryEntries("requirements-*.json") }
            .flatMap { file -> Files.newBufferedReader(file).use { mapper.readValue<List<RequirementResult>>(it) } }
}

/** The end-to-end journeys' results, as web/e2e's requirement reporter writes them: results, and `run.json`. */
object JourneysReader {
    private val mapper = JsonMapper.builder().addModule(kotlinModule()).build()

    fun read(directory: Path): Journeys {
        val run = directory.resolve(RUN_FILE)
        val commit = if (run.isRegularFile()) Files.newBufferedReader(run).use { mapper.readValue<Run>(it) }.commit else null
        return Journeys(commit, ResultsReader.read(listOf(directory)))
    }

    private data class Run(
        val commit: String? = null,
    )

    const val RUN_FILE = "run.json"
}

internal data class Options(
    val registry: Path,
    val output: Path,
    val results: List<Path>,
    val release: Release?,
    val journeys: Path?,
    val notes: Path?,
    val previousRegistry: Path?,
) {
    companion object {
        private val IST: ZoneId = ZoneId.of("Asia/Kolkata")

        fun parse(
            args: Array<String>,
            today: LocalDate = LocalDate.now(IST),
        ): Options {
            require(args.size % 2 == 0) { USAGE }
            val pairs = args.toList().chunked(2).map { (name, value) -> name to value }
            require(pairs.all { (name, _) -> name in NAMES }) { USAGE }

            fun last(name: String): String? = pairs.lastOrNull { it.first == name }?.second
            val version = last("--release")
            val release =
                version?.let {
                    require(listOf("--commit", "--journeys", "--notes").all { name -> last(name) != null }) { USAGE }
                    Release(
                        version = it,
                        commit = checkNotNull(last("--commit")),
                        builtOn = last("--built-on")?.let(LocalDate::parse) ?: today,
                        draft = last("--draft").toBoolean(),
                        goLive = last("--go-live").toBoolean(),
                    )
                }
            return Options(
                registry = Path.of(requireNotNull(last("--registry")) { USAGE }),
                output = Path.of(requireNotNull(last("--output")) { USAGE }),
                results = pairs.filter { it.first == "--results" }.map { Path.of(it.second) },
                release = release,
                journeys = last("--journeys")?.let(Path::of),
                notes = last("--notes")?.let(Path::of),
                previousRegistry = last("--previous-registry")?.let(Path::of),
            )
        }

        private val NAMES =
            setOf(
                "--registry",
                "--output",
                "--results",
                "--release",
                "--commit",
                "--journeys",
                "--notes",
                "--previous-registry",
                "--built-on",
                "--draft",
                "--go-live",
            )
        private const val USAGE =
            "Usage: --registry <dir> --output <dir> [--results <dir>]... " +
                "[--release <version> --commit <sha> --journeys <dir> --notes <file> " +
                "[--previous-registry <dir>] [--built-on <yyyy-mm-dd>] [--draft true] [--go-live true]]"
    }
}
