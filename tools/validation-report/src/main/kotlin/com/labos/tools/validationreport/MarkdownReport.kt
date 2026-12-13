package com.labos.tools.validationreport

import com.labos.testkit.RequirementResult.Status

/**
 * The traceability matrix as Markdown, readable in a pull request and in the release's validation
 * report. It carries no date or version, so the same build always gives the same file; the release
 * report adds those.
 */
object MarkdownReport {
    fun render(traceability: Traceability): String =
        buildString {
            val rows = traceability.rows
            appendLine("# Traceability matrix")
            appendLine()
            appendLine("Requirements from `docs/requirements`, joined with the tests of this build (implementation guide §13.5).")
            appendLine()
            appendLine(summaryOf(rows))
            appendLine()
            val problems = traceability.problems
            if (problems.isNotEmpty()) {
                appendLine("## Problems")
                appendLine()
                problems.forEach { appendLine("- $it") }
                appendLine()
            }
            appendLine("| Requirement | Title | Risk | Verification | Passed | Failed | Coverage |")
            appendLine("|---|---|---|---|---:|---:|---|")
            rows.forEach { row ->
                val requirement = row.requirement
                appendLine(
                    "| ${requirement.id} | ${cell(requirement.title)} | ${requirement.risk.name.lowercase()} | " +
                        "${requirement.verify.name.lowercase()} | ${row.passed} | ${row.failed} | ${row.coverage.label} |",
                )
            }
            appendLine()
            appendLine("## Tests by requirement")
            rows.filter { it.tests.isNotEmpty() }.forEach { row ->
                appendLine()
                appendLine("### ${row.requirement.id}: ${row.requirement.title}")
                appendLine()
                row.tests.sortedBy { it.test }.forEach { appendLine("- ${statusOf(it.status)}: `${it.test}`") }
            }
        }

    private fun summaryOf(rows: List<TracedRequirement>): String {
        val counts = Coverage.entries.joinToString { coverage -> "${rows.count { it.coverage == coverage }} ${coverage.label.lowercase()}" }
        return "**${rows.size} requirements:** $counts"
    }

    private fun statusOf(status: Status): String =
        when (status) {
            Status.PASSED -> "passed"
            Status.FAILED -> "**failed**"
            Status.ABORTED -> "skipped"
        }

    private fun cell(text: String): String = text.replace("|", "\\|")
}
