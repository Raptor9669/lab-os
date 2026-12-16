package com.labos.platform.internal.rulepacks

import com.labos.platform.EstablishmentRegistration
import com.labos.platform.RegistrationDocument
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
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
            listOf("in-national/2027.1", "in-dl/2027.1", "in-hr/2027.1", "in-up/2027.1")

        shipped.forState("IN-HR").let {
            it.id shouldBe "in-hr"
            it.version shouldBe "2027.1"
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
    fun `a version's content hash changes with anything it says`() {
        val haryana = shipped.versions.first { it.key == "in-hr/2027.1" }

        haryana.contentHash() shouldBe haryana.copy().contentHash()
        (haryana.copy(sources = haryana.sources + "Another").contentHash() == haryana.contentHash()) shouldBe false
        (haryana.copy(establishmentRegistration = null).contentHash() == haryana.contentHash()) shouldBe false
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
    }
}
