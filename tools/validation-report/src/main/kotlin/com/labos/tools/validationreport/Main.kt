package com.labos.tools.validationreport

import com.labos.testkit.RequirementResult
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.readValue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeText
import kotlin.system.exitProcess

/**
 * Builds the traceability matrix (implementation guide §13.5).
 *
 * `--registry <dir> --output <dir> [--results <dir>]...`: reads the requirement registry and the
 * folders of requirement results the tests wrote, writes `traceability.md` into the output folder,
 * and exits with status 1 when the matrix has problems.
 */
fun main(args: Array<String>) {
    val options = Options.parse(args)
    val traceability = Traceability(RegistryReader.read(options.registry), ResultsReader.read(options.results))

    Files.createDirectories(options.output)
    val report = options.output.resolve("traceability.md")
    report.writeText(MarkdownReport.render(traceability))

    val problems = traceability.problems
    if (problems.isNotEmpty()) {
        System.err.println("The traceability matrix has problems (see $report):")
        problems.forEach { System.err.println("  - $it") }
        exitProcess(1)
    }
    println("Traceability matrix: ${traceability.rows.size} requirements, written to $report")
}

/** The requirement results the tests wrote (libs/testkit's RequirementResultsListener). */
object ResultsReader {
    private val mapper = JsonMapper.builder().addModule(kotlinModule()).build()

    /** Every result in the JSON files of [directories]; a folder that doesn't exist holds none. */
    fun read(directories: List<Path>): List<RequirementResult> =
        directories
            .filter { it.isDirectory() }
            .flatMap { directory -> directory.listDirectoryEntries().filter { it.extension == "json" } }
            .flatMap { file -> Files.newBufferedReader(file).use { mapper.readValue<List<RequirementResult>>(it) } }
}

internal data class Options(
    val registry: Path,
    val output: Path,
    val results: List<Path>,
) {
    companion object {
        fun parse(args: Array<String>): Options {
            require(args.size % 2 == 0) { USAGE }
            val pairs = args.toList().chunked(2).map { (name, value) -> name to Path.of(value) }
            require(pairs.all { (name, _) -> name in NAMES }) { USAGE }
            return Options(
                registry = requireNotNull(pairs.lastOrNull { it.first == "--registry" }?.second) { USAGE },
                output = requireNotNull(pairs.lastOrNull { it.first == "--output" }?.second) { USAGE },
                results = pairs.filter { it.first == "--results" }.map { it.second },
            )
        }

        private val NAMES = setOf("--registry", "--output", "--results")
        private const val USAGE = "Usage: --registry <dir> --output <dir> [--results <dir>]..."
    }
}
