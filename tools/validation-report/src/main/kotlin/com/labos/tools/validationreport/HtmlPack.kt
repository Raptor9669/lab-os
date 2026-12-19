package com.labos.tools.validationreport

import com.labos.testkit.RequirementResult.Status
import java.time.format.DateTimeFormatter

/**
 * The validation pack as one self-contained HTML page with no scripts, which prints on A4 for the
 * lab's quality manager and pathologist to sign (ADR-095).
 */
object HtmlPack {
    private val DATE = DateTimeFormatter.ofPattern("dd-MM-uuuu")

    /** A cell left blank for a person to fill in on the printed pack. */
    private const val BLANK = """<td class="blank"></td>"""

    /** The start of a cell holding a number. */
    private const val NUMBER = """<td class="number">"""

    private val STYLE =
        """
        @page { size: A4; margin: 16mm 14mm; }
        body { font-family: "Noto Sans", Arial, sans-serif; font-size: 10pt; color: #111; line-height: 1.4; }
        h1 { font-size: 18pt; margin: 0 0 4pt; }
        h2 { font-size: 13pt; margin: 18pt 0 6pt; border-bottom: 1px solid #999; break-after: avoid; }
        h3 { font-size: 10.5pt; margin: 10pt 0 2pt; break-after: avoid; }
        table { border-collapse: collapse; width: 100%; margin: 4pt 0; }
        th, td { border: 1px solid #999; padding: 2pt 4pt; text-align: left; vertical-align: top; }
        th { background: #eee; }
        tr { break-inside: avoid; }
        td.number { text-align: right; font-variant-numeric: tabular-nums; }
        td.blank { height: 18pt; min-width: 60pt; }
        .draft { border: 2px solid #000; padding: 4pt 8pt; font-weight: bold; margin: 6pt 0; }
        .problem { font-weight: bold; }
        .sign td { height: 30pt; }
        ul.tests { margin: 0; padding-left: 14pt; font-family: monospace; font-size: 8pt; }
        """.trimIndent()

    fun render(pack: Pack): String =
        buildString {
            val release = pack.release
            appendLine("<!DOCTYPE html>")
            appendLine("<html lang=\"en\">")
            appendLine("<head>")
            appendLine("<meta charset=\"utf-8\">")
            appendLine("<title>${text("Lab OS ${release.version}: validation pack")}</title>")
            appendLine("<style>\n$STYLE\n</style>")
            appendLine("</head>")
            appendLine("<body>")
            release(pack)
            changes(pack.changes)
            evidence(pack)
            checkedByPeople(pack.checkedByPeople)
            notes(pack.notes)
            if (release.goLive) labChecks()
            signOff(release.goLive)
            matrix(pack.traceability)
            appendLine("</body>")
            appendLine("</html>")
        }

    private fun StringBuilder.release(pack: Pack) {
        val release = pack.release
        appendLine("<h1>Lab OS ${text(release.version)}: validation pack</h1>")
        if (release.draft) {
            appendLine("<p class=\"draft\">Draft, built from uncommitted changes: not a release, and not for sign-off.</p>")
        }
        appendLine("<table>")
        row("Version", release.version)
        row("Commit", release.commit)
        row("Built on", DATE.format(release.builtOn))
        row("For", if (release.goLive) "A lab's go-live: the release, and the lab's own verification" else "A release")
        appendLine("</table>")
        appendLine(
            "<p>Lab OS is a laboratory information system. This pack is the evidence that this release does what its " +
                "requirements say, for change control under ISO 15189:2022 §7.11 and NABL 112A (implementation guide §13.5).</p>",
        )
    }

    private fun StringBuilder.changes(changes: Changes) {
        appendLine("<h2>1. The changes</h2>")
        if (changes.first) {
            appendLine(
                "<p>The first validated release: each of its ${changes.added.size} requirements is new, and listed in the appendix.</p>",
            )
            return
        }
        if (changes.added.isEmpty() && changes.changed.isEmpty() && changes.withdrawn.isEmpty()) {
            appendLine("<p>No requirement is added, changed or withdrawn since the previous release.</p>")
            return
        }
        requirementTable("Added", changes.added)
        requirementTable("Changed", changes.changed)
        requirementTable("Withdrawn", changes.withdrawn)
    }

    private fun StringBuilder.requirementTable(
        heading: String,
        requirements: List<Requirement>,
    ) {
        if (requirements.isEmpty()) return
        appendLine("<h3>${text(heading)}: ${requirements.size}</h3>")
        appendLine("<table><tr><th>Requirement</th><th>Title</th><th>Risk</th></tr>")
        requirements.forEach { cells(it.id, it.title, it.risk.name.lowercase()) }
        appendLine("</table>")
    }

    private fun StringBuilder.evidence(pack: Pack) {
        val rows = pack.traceability.rows
        appendLine("<h2>2. The evidence</h2>")
        appendLine("<table>")
        appendLine("<tr><th>Requirements</th><th>Count</th></tr>")
        numberRow("In the registry", rows.size)
        numberRow("Verified by unit, module, database and API tests", pack.verifiedByTests)
        numberRow("Verified by end-to-end journeys", pack.verifiedByJourneys)
        Coverage.entries.forEach { coverage -> numberRow(coverage.label, rows.count { it.coverage == coverage }) }
        appendLine("</table>")
        appendLine("<p>Each requirement with its tests is in the appendix.</p>")
    }

    private fun StringBuilder.checkedByPeople(requirements: List<Requirement>) {
        appendLine("<h2>3. What a person checks</h2>")
        if (requirements.isEmpty()) {
            appendLine("<p>Every requirement is verified by an automated test.</p>")
            return
        }
        appendLine("<p>Each of these is verified by a person, for this release, and recorded here.</p>")
        appendLine("<table><tr><th>Requirement</th><th>Title</th><th>How</th><th>Checked by</th><th>Date</th><th>Result</th></tr>")
        requirements.forEach { requirement ->
            append("<tr><td>${text(requirement.id)}</td><td>${text(requirement.title)}</td><td>${requirement.verify.name.lowercase()}</td>")
            appendLine("$BLANK$BLANK$BLANK</tr>")
        }
        appendLine("</table>")
    }

    private fun StringBuilder.notes(notes: ReleaseNotes) {
        appendLine("<h2>4. Open defects</h2>")
        if (notes.defects.isEmpty()) {
            appendLine("<p>The release ships with no known open defect.</p>")
        } else {
            appendLine("<table><tr><th>Defect</th><th>Title</th><th>Risk</th><th>Requirements</th><th>Workaround</th></tr>")
            notes.defects.forEach { cells(it.id, it.title, it.risk.name.lowercase(), it.requirements.joinToString(), it.workaround) }
            appendLine("</table>")
        }
        appendLine("<h2>5. Changes that ship switched off</h2>")
        if (notes.switchedOff.isEmpty()) {
            appendLine("<p>No change to results or reports ships switched off in this release.</p>")
        } else {
            appendLine(
                "<p>Each lab's quality manager reviews each of these, then switches it on for the lab (plan §12.4).</p>",
            )
            appendLine("<table><tr><th>Change</th><th>Feature</th><th>Requirements</th><th>What to review</th></tr>")
            notes.switchedOff.forEach { cells(it.title, it.entitlement, it.requirements.joinToString(), it.review) }
            appendLine("</table>")
        }
    }

    private fun StringBuilder.labChecks() {
        appendLine("<h2>6. The lab's own verification</h2>")
        appendLine(
            "<p>Lab OS keeps each record named; the lab checks each one, and those who sign below confirm it. " +
                "Lab OS doesn't judge these.</p>",
        )
        appendLine("<table><tr><th>What the lab checks</th><th>Where the record is</th><th>Done by</th><th>Date</th></tr>")
        Pack.LAB_CHECKS.forEach { check ->
            appendLine(
                "<tr><td>${text(check.check)}</td><td>${text(check.record)}</td>$BLANK$BLANK</tr>",
            )
        }
        appendLine("</table>")
    }

    private fun StringBuilder.signOff(goLive: Boolean) {
        appendLine("<h2>Sign-off</h2>")
        appendLine(
            if (goLive) {
                "<p>We have reviewed this pack and the lab's own verification, and approve Lab OS for use in the lab.</p>"
            } else {
                "<p>I have reviewed this pack, and approve this release for use in the lab.</p>"
            },
        )
        appendLine("<table class=\"sign\"><tr><th>Role</th><th>Name</th><th>Signature</th><th>Date</th></tr>")
        val roles = if (goLive) listOf("Quality manager", "Pathologist") else listOf("Quality manager")
        roles.forEach { appendLine("<tr><td>${text(it)}</td><td></td><td></td><td></td></tr>") }
        appendLine("</table>")
    }

    private fun StringBuilder.matrix(traceability: Traceability) {
        appendLine("<h2>Appendix: the traceability matrix</h2>")
        traceability.problems.forEach { appendLine("<p class=\"problem\">${text(it)}</p>") }
        appendLine(
            "<table><tr><th>Requirement</th><th>Title</th><th>Risk</th><th>Verification</th>" +
                "<th>Passed</th><th>Failed</th><th>Coverage</th></tr>",
        )
        traceability.rows.forEach { row ->
            val requirement = row.requirement
            append("<tr><td>${text(requirement.id)}</td><td>${text(requirement.title)}</td>")
            append("<td>${requirement.risk.name.lowercase()}</td><td>${requirement.verify.name.lowercase()}</td>")
            appendLine(
                "$NUMBER${row.passed}</td>$NUMBER${row.failed}</td><td>${text(row.coverage.label)}</td></tr>",
            )
        }
        appendLine("</table>")
        appendLine("<h3>Tests by requirement</h3>")
        traceability.rows.filter { it.tests.isNotEmpty() }.forEach { row ->
            appendLine("<h3>${text(row.requirement.id)}: ${text(row.requirement.title)}</h3>")
            appendLine("<ul class=\"tests\">")
            row.tests.sortedBy { it.test }.forEach { appendLine("<li>${statusOf(it.status)}: ${text(it.test)}</li>") }
            appendLine("</ul>")
        }
    }

    private fun StringBuilder.row(
        heading: String,
        value: String,
    ) {
        appendLine("<tr><th>${text(heading)}</th><td>${text(value)}</td></tr>")
    }

    private fun StringBuilder.numberRow(
        heading: String,
        value: Int,
    ) {
        appendLine("<tr><td>${text(heading)}</td>$NUMBER$value</td></tr>")
    }

    private fun StringBuilder.cells(vararg values: String) {
        appendLine(values.joinToString("", "<tr>", "</tr>") { "<td>${text(it)}</td>" })
    }

    private fun statusOf(status: Status): String =
        when (status) {
            Status.PASSED -> "passed"
            Status.FAILED -> "<strong>failed</strong>"
            Status.ABORTED -> "skipped"
        }

    /** [value] escaped for HTML text and attributes. */
    fun text(value: String): String =
        buildString(value.length) {
            value.forEach { char ->
                when (char) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(char)
                }
            }
        }
}
