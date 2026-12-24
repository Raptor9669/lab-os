package com.labos.hl7

import com.labos.astm.MessageError
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

/** Reading HL7 v2 results and answering them. Synthetic messages, of no analyzer model. */
@Verifies("REQ-INST-015")
internal class Hl7MessageTest {
    private val obr = checkNotNull(Hl7Dialects.find("hl7-v2-obr"))
    private val spm = checkNotNull(Hl7Dialects.find("hl7-v2-spm"))
    private val at = LocalDateTime.parse("2026-12-15T09:30:00")

    private fun message(vararg segments: String) = Hl7Message.parse(segments.joinToString("\r", postfix = "\r"))

    private fun header(
        type: String = "ORU^R01",
        version: String = "2.3.1",
        more: String = "",
    ) = "MSH|^~\\&|SYN|LAB|||20261215092900||$type|42|P|$version$more"

    @Test
    fun `each observation is read with its order's sample ID and its exact text`() {
        val read =
            obr.read(
                message(
                    header(),
                    "PID|1",
                    "OBR|1||2612150001|CBC",
                    "OBX|1|NM|WBC^White cells||07.50|10*3/uL|4.00-11.00|N|||F|||20261215092812||||SYN-1",
                    "NTE|1||Checked",
                    "OBX|2|SN|CRP||<^5|mg/L",
                    "OBX|3|CE|HBSAG||NEG^Negative",
                    "OBX|4|ST|NOTE||A \\T\\ B~second",
                    "OBX|5|ED|HISTO||^Image^PNG^Base64^AAAA",
                    "OBR|2||2612150002|CBC",
                    "OBX|1|NM|WBC||6.1|10*3/uL",
                ),
            )
        read.results.map { listOf(it.record, it.sampleId, it.test, it.value, it.units) } shouldContainExactly
            listOf(
                listOf(4, "2612150001", "WBC", "07.50", "10*3/uL"),
                listOf(6, "2612150001", "CRP", "<5", "mg/L"),
                listOf(7, "2612150001", "HBSAG", "NEG", ""),
                listOf(8, "2612150001", "NOTE", "A & B~second", ""),
                listOf(11, "2612150002", "WBC", "6.1", "10*3/uL"),
            )
        val first = read.results.first()
        listOf(first.referenceRange, first.flags, first.status, first.completedAt, first.instrument) shouldContainExactly
            listOf("4.00-11.00", "N", "F", "20261215092812", "SYN-1")
        read.results.none { it.qc } shouldBe true
    }

    @Test
    fun `a specimen names its orders' sample, before them in OUL and after them in ORU, and marks a control`() {
        val oul =
            spm.read(
                message(
                    header("OUL^R22^OUL_R22", "2.5.1"),
                    "SPM|1|2612150001||BLD|||||||P",
                    "OBX|1|NM|VOLUME||3|mL",
                    "OBR|1||A1|CBC",
                    "OBX|1|NM|WBC||7.5",
                    "SPM|2|QC-L1||BLD|||||||Q",
                    "OBR|1||A2|CBC",
                    "OBX|1|NM|WBC||7.1",
                ),
            )
        oul.results.map { listOf(it.sampleId, it.test, it.qc) } shouldContainExactly
            listOf(listOf("2612150001", "WBC", false), listOf("QC-L1", "WBC", true))

        val oru =
            spm.read(
                message(
                    header("ORU^R01^ORU_R01", "2.5.1"),
                    "PID|1",
                    "OBR|1||A1|CBC",
                    "OBX|1|NM|WBC||7.5",
                    "SPM|1|2612150001",
                    "OBR|2||A2|CBC",
                    "OBX|1|NM|WBC||7.1",
                ),
            )
        // The second order names no specimen: its result has no sample ID, rather than the first's.
        oru.results.map { it.sampleId } shouldContainExactly listOf("2612150001", "")
    }

    @Test
    fun `an older message's control is told by its specimen's role, and only the standard's mark counts`() {
        fun control(source: String) =
            obr.read(message(header(version = "2.4"), "OBR|1||QC-L1|CBC|||||||||||$source", "OBX|1|NM|HGB||13.0|g/dL")).results.single().qc
        control("BLD^^^^^^Q") shouldBe true
        control("BLD^^^^^^P") shouldBe false
        control("BLD") shouldBe false
        control("Q") shouldBe false
    }

    @Test
    fun `an acknowledgement comes from the application the sender named, with its character set and profile`() {
        message("MSH|^~\\&|SYN|LAB|LIS|HOST|1||OUL^R22^OUL_R22|42|P|2.5.1|||NE|AL||UNICODE UTF-8|||LAB-29^IHE")
            .acknowledgements(Hl7Outcome.ACCEPTED, "7", at) shouldContainExactly
            listOf(
                "MSH|^~\\&|LIS|HOST|SYN|LAB|20261215093000||ACK^R22^ACK|7|P|2.5.1||||||UNICODE UTF-8|||LAB-29^IHE\rMSA|AA|42\r",
            )
    }

    @Test
    fun `an acknowledgement echoes the message's ID, and comes as the sender asked`() {
        message(header()).acknowledgements(Hl7Outcome.ACCEPTED, "7", at) shouldContainExactly
            listOf("MSH|^~\\&|Lab Connect||SYN|LAB|20261215093000||ACK^R01^ACK|7|P|2.3.1\rMSA|AA|42\r")
        message(header()).acknowledgements(Hl7Outcome.REJECTED, "7", at, "Not | this").single().substringAfter('\r') shouldBe
            "MSA|AR|42|Not \\F\\ this\r"

        fun codes(
            asked: String,
            outcome: Hl7Outcome,
        ) = message(header(more = asked)).acknowledgements(outcome, "7", at).map { it.substringAfter("MSA|").substringBefore('|') }
        codes("|||NE|AL", Hl7Outcome.ACCEPTED) shouldContainExactly listOf("AA")
        codes("|||AL|NE", Hl7Outcome.ACCEPTED) shouldContainExactly listOf("CA")
        codes("|||AL|ER", Hl7Outcome.ERROR) shouldContainExactly listOf("CE", "AE")
        codes("|||ER|SU", Hl7Outcome.ACCEPTED) shouldContainExactly listOf("AA")
        codes("|||NE|NE", Hl7Outcome.ACCEPTED).shouldBeEmpty()
        // Some analyzers put a code of their own there, which asks for nothing the standard knows.
        codes("||||2", Hl7Outcome.ACCEPTED) shouldContainExactly listOf("AA")
    }

    @Test
    fun `other delimiters and version 2_7's truncation character are read, and what isn't a message is refused`() {
        val other = message("MSH#*~\\&#SYN#LAB###1##ORU*R01#42#P#2.3.1", "OBR#1##S1", "OBX#1#NM#WBC*x##7.5")
        obr.read(other).results.single().let { listOf(it.sampleId, it.test, it.value) } shouldContainExactly listOf("S1", "WBC", "7.5")
        message("MSH|^~\\&#|SYN|LAB|||1||ORU^R01|42|P|2.7").type shouldBe "ORU"
        shouldThrow<MessageError> { message("H|\\^&") }
        shouldThrow<MessageError> { message("MSH|") }
        shouldThrow<MessageError> { Hl7Message.parse("") }
        message(header(), "OBR|1||S1", "a stray line").unreadable shouldContainExactly listOf(3)
        message(header("ACK^R01")).acknowledges shouldBe true
        message(header("QRY^Q02")).hasResults shouldBe false
    }

    @Test
    fun `dialects are data, found by code`() {
        Hl7Dialects.codes shouldBe setOf("hl7-v2-obr", "hl7-v2-spm", "ihe-law")
        Hl7Dialects.find("ihe-law")?.orders shouldBe Hl7Orders("99LAB")
        obr.orders shouldBe null
        Hl7Dialects.find("no-such-model") shouldBe null
    }
}
