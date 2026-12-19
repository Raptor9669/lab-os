package com.labos.tools.validationreport

import com.labos.testkit.RequirementResult
import com.labos.testkit.RequirementResult.Status
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.LocalDate
import kotlin.io.path.writeText

class PackTest {
    @TempDir
    lateinit var folder: Path

    private val requirements =
        listOf(
            requirement("REQ-PLAT-001", Risk.HIGH),
            requirement("REQ-PLAT-002", Risk.MEDIUM),
            requirement("REQ-PLAT-003", Risk.LOW, Verification.INSPECTION),
        )
    private val tests = listOf(result("REQ-PLAT-001", "com.labos.ExampleTest#works"))
    private val journeys = Journeys(COMMIT, listOf(result("REQ-PLAT-002", "e2e example.spec.ts › Example › a <journey>")))

    @Test
    @Verifies("REQ-OPS-001")
    fun `the pack names the release, its changes, its evidence and what people check and sign`() {
        val previous = listOf(requirement("REQ-PLAT-001", Risk.MEDIUM), requirement("REQ-PLAT-009", Risk.LOW))
        val pack = pack(changes = Changes.between(previous, requirements))

        pack.problems.shouldBeEmpty()
        pack.verifiedByTests shouldBe 1
        pack.verifiedByJourneys shouldBe 1
        pack.changes.added.map { it.id } shouldContainExactly listOf("REQ-PLAT-002", "REQ-PLAT-003")
        pack.changes.changed.map { it.id } shouldContainExactly listOf("REQ-PLAT-001")
        pack.changes.withdrawn.map { it.id } shouldContainExactly listOf("REQ-PLAT-009")

        val page = HtmlPack.render(pack)
        page shouldContain "<h1>Lab OS 2026.12.1: validation pack</h1>"
        page shouldContain "<tr><th>Commit</th><td>$COMMIT</td></tr>"
        page shouldContain "<tr><th>Built on</th><td>19-12-2026</td></tr>"
        page shouldContain "<h3>Withdrawn: 1</h3>"
        page shouldContain "<tr><td>Verified by end-to-end journeys</td><td class=\"number\">1</td></tr>"
        page shouldContain "<td>REQ-PLAT-003</td><td>Title of REQ-PLAT-003</td><td>inspection</td>"
        // A journey's title is text, never markup.
        page shouldContain "passed: e2e example.spec.ts › Example › a &lt;journey&gt;"
        page shouldContain "The release ships with no known open defect."
        page shouldContain "<tr><td>Quality manager</td>"
        page shouldNotContain "Pathologist"
        page shouldNotContain "Draft"
        page shouldNotContain "<script"
    }

    @Test
    @Verifies("REQ-OPS-001")
    fun `the release's defects and switched-off changes come from its notes, and a draft says so`() {
        val file = folder.resolve("release.yaml")
        file.writeText(
            """
            defects:
              - id: DEF-001
                title: A long name wraps on the label
                risk: low
                requirements: [REQ-PLAT-002]
                workaround: Print the label again with the short name
            switchedOff:
              - title: A new formula
                entitlement: results.new-formula
                requirements: [REQ-PLAT-001]
                review: Compare ten results with the old formula
            """.trimIndent(),
        )
        val pack = pack(notes = ReleaseNotesReader.read(file), release = release(draft = true))

        pack.problems.shouldBeEmpty()
        val page = HtmlPack.render(pack)
        page shouldContain "Draft, built from uncommitted changes: not a release, and not for sign-off."
        page shouldContain
            "<tr><td>DEF-001</td><td>A long name wraps on the label</td><td>low</td><td>REQ-PLAT-002</td>" +
            "<td>Print the label again with the short name</td></tr>"
        page shouldContain "<td>results.new-formula</td>"
        page shouldContain "The first validated release: each of its 3 requirements is new"
    }

    @Test
    @Verifies("REQ-OPS-002")
    fun `a pack is refused on failing or missing evidence, journeys of another commit, or notes it can't read`() {
        pack(journeys = Journeys(null, emptyList())).problems shouldContainExactly
            listOf("There are no end-to-end journey results: run the journeys on this commit first")
        pack(journeys = journeys.copy(commit = "0123456")).problems shouldContainExactly
            listOf("The journeys ran on 0123456, not on $COMMIT")
        pack(tests = tests + result("REQ-PLAT-002", "com.labos.ExampleTest#fails", Status.FAILED)).problems shouldContainExactly
            listOf("REQ-PLAT-002 has 1 failing test(s)")
        pack(tests = emptyList()).problems shouldContainExactly listOf("REQ-PLAT-001 is high-risk and has no passing automated test")

        val file = folder.resolve("release.yaml")
        file.writeText(
            """
            defects:
              - id: BUG-1
                risk: severe
                requirements: [REQ-PLAT-404]
                workaround: None
            switchedOff:
              - title: A change
                entitlement: New Formula
                requirements: [REQ-PLAT-001]
            """.trimIndent(),
        )
        val notes = ReleaseNotesReader.read(file)
        notes.problems shouldContainExactly
            listOf(
                "release.yaml: defect BUG-1 needs an id like DEF-001",
                "release.yaml: defect BUG-1 has no title",
                "release.yaml: defect BUG-1 needs a risk of low, medium or high",
                "release.yaml: switched-off change 1 needs an entitlement like results.new-formula",
                "release.yaml: switched-off change 1 says nothing to review",
            )
        ReleaseNotesReader.read(folder.resolve("missing.yaml")).problems.single() shouldContain "don't exist"

        file.writeText(
            """
            defects:
              - id: DEF-001
                title: T
                risk: low
                requirements: [REQ-PLAT-404]
                workaround: W
            """.trimIndent(),
        )
        pack(notes = ReleaseNotesReader.read(file)).problems shouldContainExactly
            listOf("The release notes name REQ-PLAT-404, which is not in the registry")
    }

    @Test
    @Verifies("REQ-OPS-003")
    fun `a go-live pack adds the lab's own verification and the pathologist's sign-off`() {
        val page = HtmlPack.render(pack(release = release(goLive = true)))

        page shouldContain "<h2>6. The lab's own verification</h2>"
        Pack.LAB_CHECKS.forEach { page shouldContain HtmlPack.text(it.record) }
        page shouldContain "<td>Parallel run (ADR-094)</td>"
        page shouldContain "<tr><td>Quality manager</td>"
        page shouldContain "<tr><td>Pathologist</td>"
    }

    @Test
    fun `the options name a release only with its commit, journeys and notes`() {
        val base = arrayOf("--registry", "r", "--output", "o")
        Options.parse(base).release shouldBe null
        val options =
            Options.parse(
                base + arrayOf("--release", "1.0", "--commit", COMMIT, "--journeys", "j", "--notes", "n.yaml", "--draft", "true"),
                today = LocalDate.of(2026, 12, 19),
            )
        options.release shouldBe Release("1.0", COMMIT, LocalDate.of(2026, 12, 19), draft = true, goLive = false)
        runCatching { Options.parse(base + arrayOf("--release", "1.0")) }.isFailure shouldBe true
    }

    private fun pack(
        release: Release = release(),
        tests: List<RequirementResult> = this.tests,
        journeys: Journeys = this.journeys,
        notes: ReleaseNotes = ReleaseNotes(emptyList(), emptyList(), emptyList()),
        changes: Changes = Changes.between(null, requirements),
    ) = Pack(release, Registry(requirements, emptyList()), tests, journeys, notes, changes)

    private fun release(
        draft: Boolean = false,
        goLive: Boolean = false,
    ) = Release("2026.12.1", COMMIT, LocalDate.of(2026, 12, 19), draft, goLive)

    private fun requirement(
        id: String,
        risk: Risk,
        verify: Verification = Verification.AUTOMATED,
    ) = Requirement(id, "Title of $id", "Statement of $id", listOf("guide §13.5"), risk, verify)

    private fun result(
        id: String,
        test: String,
        status: Status = Status.PASSED,
    ) = RequirementResult(id, test, status)

    private companion object {
        const val COMMIT = "d22a964"
    }
}
