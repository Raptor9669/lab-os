package com.labos.platform.internal.rulepacks

import com.labos.platform.Degree
import com.labos.platform.Department
import com.labos.platform.EstablishmentRegistration
import com.labos.platform.PresenceRule
import com.labos.platform.Qualification
import com.labos.platform.RegistrationDocument
import com.labos.platform.Subject
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The rule-packs (ADR-045): the ones that ship, and the mistakes that stop a server. */
class RulePackCatalogueTest {
    private val shipped = RulePackCatalogue(RulePackFiles.readAll())

    @Test
    @Verifies("REQ-PLAT-021")
    fun `a site follows its state's pack, or the national pack where its state has none`() {
        shipped.versions.map { it.key } shouldContainExactlyInAnyOrder
            listOf("2027.1", "2027.2", "2027.3").flatMap { version ->
                listOf("in-national", "in-dl", "in-hr", "in-up").map { "$it/$version" }
            }

        shipped.forState("IN-HR").let {
            it.id shouldBe "in-hr"
            it.version shouldBe "2027.3"
            it.establishmentRegistration shouldBe
                EstablishmentRegistration(
                    "Clinical Establishments (Registration and Regulation) Act, 2010",
                    "CE Registration No.",
                    setOf(RegistrationDocument.REPORT, RegistrationDocument.BILL),
                )
            it.showsRegistrationOn(RegistrationDocument.REPORT) shouldBe true
        }
        shipped.forState("IN-UP").showsRegistrationOn(RegistrationDocument.BILL) shouldBe true
        shipped.forState("IN-DL").let {
            it.id shouldBe "in-dl"
            it.establishmentRegistration.shouldBeNull()
        }
        shipped.forState("IN-MH").id shouldBe "in-national"
    }

    @Test
    @Verifies("REQ-PLAT-024")
    fun `the national pack says which departments each subject's postgraduates sign for, and every state takes it`() {
        val national = shipped.forState("IN-MH").signatories.shouldNotBeNull()

        national.departmentsBySubject shouldBe
            mapOf(
                Subject.PATHOLOGY to
                    setOf(Department.HAEMATOLOGY, Department.CLINICAL_PATHOLOGY, Department.HISTOPATHOLOGY, Department.CYTOPATHOLOGY),
                Subject.MICROBIOLOGY to setOf(Department.MICROBIOLOGY),
                Subject.BIOCHEMISTRY to setOf(Department.BIOCHEMISTRY),
            )
        listOf("IN-HR", "IN-UP", "IN-DL").forEach { shipped.forState(it).signatories shouldBe national }
        national.departmentsFor(setOf(Qualification(Degree.DNB, Subject.MICROBIOLOGY))) shouldBe setOf(Department.MICROBIOLOGY)
        // The versions published before packs said who signs which reports still say nothing of it.
        shipped.versions.filter { it.version == "2027.1" }.forEach { shipped.effective(it).signatories.shouldBeNull() }
    }

    @Test
    @Verifies("REQ-PLAT-024")
    fun `signatory rules that name an unknown subject or department, or none, stop the server`(
        @TempDir root: Path,
    ) {
        listOf(
            "subjects: {radiology: [haematology]}" to "radiology is no subject",
            "subjects: {pathology: [radiology]}" to "radiology is no department",
            "subjects: {pathology: []}" to "pathology signs for no department",
            "subjects: {pathology: [haematology, haematology]}" to "pathology names a department twice",
            "subjects: {}" to "at least one subject",
        ).forEachIndexed { index, (rules, mistake) ->
            val directory = root.resolve("case$index").also(Files::createDirectories)
            pack(directory, "in-national", "2027.1", "states: []\nsignatories: {$rules}")
            shouldThrow<IllegalArgumentException> { RulePackFiles.readAll(location(directory)) }.message shouldContain mistake
        }
    }

    @Test
    @Verifies("REQ-PLAT-021")
    fun `a state follows the newest version of its pack, in number order, with what it takes from the national pack`(
        @TempDir root: Path,
    ) {
        pack(root, "in-national", "2027.1", "states: []")
        pack(root, "in-national", "2027.2", "states: []\nestablishmentRegistration: {law: Some Act, label: Reg. No., showOn: [bill]}")
        pack(root, "in-xx", "2027.9", "extends: in-national/2027.1\nstates: [IN-XX]")
        pack(root, "in-xx", "2027.10", "extends: in-national/2027.2\nstates: [IN-XX]")

        val catalogue = RulePackCatalogue(RulePackFiles.readAll(location(root)))

        catalogue.forState("IN-XX").let {
            it.version shouldBe "2027.10"
            it.establishmentRegistration?.label shouldBe "Reg. No."
            it.showsRegistrationOn(RegistrationDocument.REPORT) shouldBe false
        }
        catalogue.forState("IN-YY").version shouldBe "2027.2"
    }

    @Test
    fun `a pack with an unknown key, a missing one, or at the wrong path stops the server`(
        @TempDir root: Path,
    ) {
        shouldThrow<IllegalArgumentException> {
            RulePackFiles.readAll(location(pack(root, "in-national", "2027.1", "states: []\nrateDisplay: required")))
        }.message shouldContain "can't be read"

        val wrongPath = root.resolve("other").also(Files::createDirectories)
        Files.writeString(
            wrongPath.resolve("in-national").also(Files::createDirectories).resolve("2027.1.yaml"),
            document("in-dl", "2027.1", "states: [IN-DL]\nextends: in-national/2027.1"),
        )
        shouldThrow<IllegalArgumentException> { RulePackFiles.readAll(location(wrongPath)) }.message shouldContain
            "rulepacks/in-dl/2027.1.yaml"

        val unsourced = root.resolve("unsourced").also(Files::createDirectories)
        pack(unsourced, "in-national", "2027.1", "states: []", sources = "[]")
        shouldThrow<IllegalArgumentException> { RulePackFiles.readAll(location(unsourced)) }.message shouldContain "cites its sources"
    }

    @Test
    fun `packs a site couldn't follow without doubt stop the server`(
        @TempDir root: Path,
    ) {
        pack(root, "in-national", "2027.1", "states: [IN-HR]")
        pack(root, "in-aa", "2027.1", "extends: in-national/2027.1\nstates: [IN-AA]")
        pack(root, "in-bb", "2027.1", "extends: in-national/2027.1\nstates: [IN-AA]")
        pack(root, "in-cc", "2027.1", "extends: in-national/2026.1\nstates: [IN-CC]")
        pack(root, "in-dd", "2027.1", "extends: in-aa/2027.1\nstates: [IN-DD]")

        val mistakes = shouldThrow<IllegalArgumentException> { RulePackCatalogue(RulePackFiles.readAll(location(root))) }.message

        mistakes shouldContain "in-national/2027.1 is the national pack, which names no state"
        mistakes shouldContain "IN-AA is named by more than one pack: in-aa, in-bb"
        mistakes shouldContain "in-cc/2027.1 extends in-national/2026.1, which isn't published"
        mistakes shouldContain "in-dd/2027.1 extends in-aa/2027.1, which isn't the national pack"
    }

    @Test
    @Verifies("REQ-REPT-011")
    fun `from 2027_3 signatories sign only at the report's site, in every state, and before it presence is recorded`() {
        listOf("IN-MH", "IN-HR", "IN-UP", "IN-DL").forEach { state ->
            shipped.forState(state).signatories.shouldNotBeNull().presenceRule shouldBe PresenceRule.ON_SITE
        }
        shipped.versions.filter { it.version == "2027.2" }.forEach { version ->
            shipped.effective(version).signatories.shouldNotBeNull().presenceRule shouldBe PresenceRule.RECORDED
        }
    }

    @Test
    @Verifies("REQ-REPT-011")
    fun `a presence rule the server doesn't know stops it`(
        @TempDir root: Path,
    ) {
        pack(root, "in-national", "2027.1", "states: []\nsignatories: {subjects: {pathology: [haematology]}, presence: somewhere}")

        shouldThrow<IllegalArgumentException> { RulePackFiles.readAll(location(root)) }.message shouldContain
            "signatories: presence somewhere is neither on_site nor recorded"
    }

    @Test
    @Verifies("REQ-PLAT-020")
    fun `a version's content hash changes with anything it says, and a field added later leaves earlier hashes as they were`() {
        val haryana = shipped.versions.first { it.key == "in-hr/2027.2" }
        val signatories = shipped.versions.first { it.key == "in-national/2027.2" }.signatories

        haryana.contentHash() shouldBe haryana.copy().contentHash()
        (haryana.copy(sources = haryana.sources + "Another").contentHash() == haryana.contentHash()) shouldBe false
        (haryana.copy(establishmentRegistration = null).contentHash() == haryana.contentHash()) shouldBe false
        (haryana.copy(signatories = signatories).contentHash() == haryana.contentHash()) shouldBe false
        val national = shipped.versions.first { it.key == "in-national/2027.3" }
        val recorded = national.signatories.shouldNotBeNull().copy(presence = PresenceRule.RECORDED)
        (national.copy(signatories = recorded).contentHash() == national.contentHash()) shouldBe false
        // As the server stored them before packs could say who signs which reports, and before they said where.
        shipped.versions.first { it.key == "in-hr/2027.1" }.contentHash() shouldBe HARYANA_2027_1_HASH
        shipped.versions.first { it.key == "in-national/2027.2" }.contentHash() shouldBe NATIONAL_2027_2_HASH
    }

    private fun pack(
        root: Path,
        id: String,
        version: String,
        body: String,
        sources: String = SOURCES,
    ): Path {
        val directory = root.resolve("rulepacks").resolve(id).also(Files::createDirectories)
        Files.writeString(directory.resolve("$version.yaml"), document(id, version, body, sources))
        return root
    }

    private fun document(
        id: String,
        version: String,
        body: String,
        sources: String = SOURCES,
    ): String =
        """
        |id: $id
        |version: "$version"
        |name: Pack $id
        |sources: $sources
        |$body
        |
        """.trimMargin()

    private fun location(root: Path): String = "file:${root.toAbsolutePath()}/**/*.yaml"

    private companion object {
        const val SOURCES = """["A test"]"""
        const val HARYANA_2027_1_HASH = "3bca38522311c2912e159eb3b866b49efbbaa1dff3bd09748c14b88c1f08990e"
        const val NATIONAL_2027_2_HASH = "dbd8cec2f8cf696c6ef975a1080f3c9131e45099323ca1b25dc082d1d8292dd4"
    }
}
