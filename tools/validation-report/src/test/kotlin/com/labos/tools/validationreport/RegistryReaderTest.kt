package com.labos.tools.validationreport

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText

class RegistryReaderTest {
    @TempDir
    lateinit var registry: Path

    @Test
    fun `a well-formed registry reads in ID order`() {
        write("plat.yaml", entry("REQ-PLAT-002") + entry("REQ-PLAT-001", risk = "high", verify = "manual"))

        val read = RegistryReader.read(registry)

        read.problems.shouldBeEmpty()
        read.requirements.map { it.id } shouldBe listOf("REQ-PLAT-001", "REQ-PLAT-002")
        read.requirements.first().risk shouldBe Risk.HIGH
        read.requirements.first().verify shouldBe Verification.MANUAL
    }

    @Test
    fun `every problem is reported, naming the file and the entry`() {
        write(
            "plat.yaml",
            entry("REQ-PLAT-001") + entry("REQ-SEC-001") + entry("REQ-PLAT-1") + entry("REQ-PLAT-003", risk = "severe", verify = "tested") +
                "- id: REQ-PLAT-004\n  title: Only a title\n",
        )
        write("sec.yaml", entry("REQ-SEC-002"))
        write("misc.yaml", entry("REQ-MISC-001"))
        write("bill.yaml", entry("REQ-BILL-001") + "  owner: someone\n")
        write("qual.yaml", entry("REQ-QUAL-001") + entry("REQ-QUAL-001"))

        RegistryReader.read(registry).problems shouldContainExactlyInAnyOrder
            listOf(
                "bill.yaml: line 9 has the unknown field 'owner'; expected id, title, statement, source, risk and verify",
                "misc.yaml: 'misc' is not an area code (guide §13.1)",
                "plat.yaml: REQ-SEC-001 belongs in sec.yaml",
                "plat.yaml: REQ-PLAT-1 is not an ID like REQ-PLAT-001",
                "plat.yaml: REQ-PLAT-003 has risk 'severe'; expected low, medium or high",
                "plat.yaml: REQ-PLAT-003 has verify 'tested'; expected automated, manual or inspection",
                "plat.yaml: REQ-PLAT-004 has no statement",
                "plat.yaml: REQ-PLAT-004 names no source",
                "plat.yaml: REQ-PLAT-004 has no risk; expected low, medium or high",
                "plat.yaml: REQ-PLAT-004 has no verify; expected automated, manual or inspection",
                "REQ-QUAL-001 is defined more than once",
            )
    }

    @Test
    fun `a missing or empty registry is a problem`() {
        val missing = registry.resolve("missing")

        RegistryReader.read(missing).problems.single() shouldBe "The registry folder $missing doesn't exist"
        RegistryReader.read(registry).problems.single() shouldBe "The registry folder $registry has no .yaml files"
    }

    private fun write(
        name: String,
        yaml: String,
    ) {
        registry.resolve(name).writeText(yaml)
    }

    private fun entry(
        id: String,
        risk: String = "medium",
        verify: String = "automated",
    ) = """
        |- id: $id
        |  title: A title
        |  statement: >
        |    A statement.
        |  source: [guide §1]
        |  risk: $risk
        |  verify: $verify
        |
        """.trimMargin()
}
