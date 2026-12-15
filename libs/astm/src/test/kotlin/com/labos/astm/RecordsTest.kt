package com.labos.astm

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

@Verifies("REQ-INST-002")
class RecordsTest {
    @Test
    fun `the header defines the delimiters, and fields, repeats and components are counted as the standard counts them`() {
        val message = AstmMessage.parse("H!@#$!!!SYNTHETIC\rO!1!S-1#A!!###WBC@###RBC\rL!1!N\r")

        message.delimiters shouldBe Delimiters('!', '@', '#', '$')
        val order = message.records[1]
        order.type shouldBe 'O'
        order.raw(3) shouldBe "S-1#A"
        order.at(FieldPosition(3)) shouldBe "S-1"
        order.at(FieldPosition(3, 2)) shouldBe "A"
        order.repeats(5) shouldBe listOf(listOf("", "", "", "WBC"), listOf("", "", "", "RBC"))
        order.raw(40) shouldBe ""
        order.at(FieldPosition(9, 3)) shouldBe ""
    }

    @Test
    fun `escape sequences are undone in values, and other sequences are kept`() {
        val record = AstmMessage.parse("H|\\^&\rC|1|I|a&F&b&S&c&R&d&E&e &H&bold&N&|G\r").records[1]

        record.text(4) shouldBe "a|b^c\\d&e &H&bold&N&"
        record.raw(4) shouldBe "a&F&b&S&c&R&d&E&e &H&bold&N&"
        Delimiters.STANDARD.escape("a|b^c\\d&e") shouldBe "a&F&b&S&c&R&d&E&e"
    }

    @Test
    fun `records are split on CR, a stray LF is ignored, and a message must start with a header`() {
        AstmMessage.parse(listOf("H|\\^&", "P|1", "L|1|N").joinToString("\r\n", postfix = "\r\n")).records.map { it.type } shouldBe
            listOf('H', 'P', 'L')

        shouldThrow<MessageError> { AstmMessage.parse("P|1\rL|1\r") }
        shouldThrow<MessageError> { AstmMessage.parse("") }
        shouldThrow<MessageError> { AstmMessage.parse("H|||\r") }
        shouldThrow<MessageError> { AstmMessage.parse("H|a^&\r") }
    }

    @Test
    fun `the writer escapes what fields hold, leaves unnamed fields empty, and its records read back`() {
        val writer = RecordWriter()

        val header = writer.header(mapOf(5 to FieldValue.of("Lab Connect"), 12 to FieldValue.of("P")))
        val order =
            writer.record(
                'O',
                mapOf(
                    2 to FieldValue.of("1"),
                    3 to FieldValue.of("S|1"),
                    5 to FieldValue.repeats(listOf(listOf("", "", "", "WBC"), listOf("", "", "", "RBC"))),
                ),
            )

        header shouldBe "H|\\^&|||Lab Connect|||||||P"
        order shouldBe "O|1|S&F&1||^^^WBC\\^^^RBC"
        val read = AstmMessage.parse("$header\r$order\r").records[1]
        read.text(3) shouldBe "S|1"
        read.repeats(5).map { it[3] } shouldBe listOf("WBC", "RBC")
    }
}

@Verifies("REQ-INST-002")
class DialectTest {
    private val dialect = checkNotNull(Dialects.find("lis02-a2"))

    @Test
    fun `the standard dialect reads each result with its sample, exact value, unit, range, flags, status and times`() {
        val message =
            AstmMessage.parse(
                listOf(
                    "H|\\^&|||SYNTHETIC^1|||||||P|LIS2-A2|20261215093000",
                    "P|1",
                    "O|1|2612150001||^^^CBC|R||||||N||||||||||||||F",
                    "R|1|^^^WBC^1|7.50|10*3/uL|4.00-11.00|N||F||||20261215092812|SYN-1",
                    "R|2|^^^HGB|9.8|g/dL|12.0&S&16.0|L||F||||20261215092812|SYN-1",
                    "O|2|QC-L1||^^^CBC|R||||||Q",
                    "R|1|^^^WBC|4.1|10*3/uL||||F",
                    "L|1|N",
                ).joinToString("\r", postfix = "\r"),
            )

        val reading = dialect.read(message)

        reading.queries shouldBe emptyList()
        reading.results.map { listOf(it.record.toString(), it.sampleId, it.test, it.value, it.units, it.qc.toString()) } shouldBe
            listOf(
                listOf("4", "2612150001", "WBC", "7.50", "10*3/uL", "false"),
                listOf("5", "2612150001", "HGB", "9.8", "g/dL", "false"),
                listOf("7", "QC-L1", "WBC", "4.1", "10*3/uL", "true"),
            )
        reading.results[1].referenceRange shouldBe "12.0^16.0"
        reading.results[1].flags shouldBe "L"
        reading.results[0].status shouldBe "F"
        reading.results[0].completedAt shouldBe "20261215092812"
        reading.results[0].instrument shouldBe "SYN-1"
    }

    @Test
    fun `a result with no order before it has no sample ID, and a query names the sample it asks about`() {
        val message = AstmMessage.parse("H|\\^&\rR|1|^^^WBC|7.5\rQ|1|^2612150001||ALL||||||||O\rL|1|N\r")

        val reading = dialect.read(message)

        reading.results.single().sampleId shouldBe ""
        reading.queries shouldBe listOf(QueryLine(3, "2612150001"))
    }

    @Test
    fun `the host answers a query with a patient and an order for each known sample, or with no information`() {
        val at = LocalDateTime.parse("2026-12-15T09:30:00")

        dialect.answer(listOf(SampleOrder("2612150001", listOf("WBC", "RBC"))), at) shouldBe
            listOf(
                "H|\\^&|||Lab Connect|||||||P|LIS2-A2|20261215093000",
                "P|1",
                "O|1|2612150001||^^^WBC\\^^^RBC|R||||||N||||||||||||||O",
                "L|1|N",
            )
        dialect.answer(emptyList(), at) shouldBe listOf("H|\\^&|||Lab Connect|||||||P|LIS2-A2|20261215093000", "L|1|I")
    }

    @Test
    fun `dialects are data, found by code`() {
        Dialects.codes shouldBe setOf("lis02-a2")
        Dialects.find("no-such-model") shouldBe null
    }
}
