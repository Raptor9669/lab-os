package com.labos.platform.internal.retention

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.ClassPathResource

/** The retention schedule an erasure names its kept records from (plan §4.7, ADR-033). */
@Verifies("REQ-CONS-006")
internal class RetentionScheduleFileTest {
    @Test
    fun `the shipped schedule reads, in English and Hindi, with every entry unconfirmed until counsel confirms it`() {
        val entries = RetentionScheduleFile.read(ClassPathResource("platform/retention-schedule.yaml"))

        entries.map { it.key } shouldContainAll listOf("reports", "requisitions", "histopathology", "accounts", "samples")
        entries.filter { it.aboutPatients }.map { it.key } shouldNotContain "quality"
        entries.all { !it.confirmed } shouldBe true
        val bilingual = setOf("en", "hi")
        entries.all { listOf(it.record, it.period, it.basis).all { texts -> texts.keys == bilingual } } shouldBe true
        entries.first { it.key == "reports" }.recordIn("mr") shouldBe "Signed reports and result data"
    }

    @Test
    fun `a schedule that breaks a rule stops the server, naming every problem`() {
        val problem =
            shouldThrow<IllegalStateException> {
                read(
                    """
                    entries:
                      - { key: Reports, aboutPatients: true, confirmed: false, record: { hi: "रिपोर्ट" }, period: { en: " " }, basis: { english: "x" } }
                      - { key: samples, aboutPatients: true, confirmed: false, record: { en: "a" }, period: { en: "b" }, basis: { en: "c" } }
                      - { key: samples, aboutPatients: true, confirmed: false, record: { en: "a" }, period: { en: "b" }, basis: { en: "c" } }
                    """.trimIndent(),
                )
            }.message.orEmpty()

        problem shouldContain "samples appears more than once"
        problem shouldContain "Reports: the key must be lower-case letters, digits and hyphens"
        problem shouldContain "Reports: record.en is missing"
        problem shouldContain "Reports: period.en is blank"
        problem shouldContain "Reports: basis.english: english is not a language code"
        shouldThrow<IllegalStateException> { read("entries: []") }.message.orEmpty() shouldContain "it has no entries"
        shouldThrow<IllegalStateException> { read("entries:\n  - { key: x, colour: red }") }.message.orEmpty() shouldContain "can't be read"
    }

    private fun read(yaml: String) = RetentionScheduleFile.read(ByteArrayResource(yaml.toByteArray(), "test schedule"))
}
