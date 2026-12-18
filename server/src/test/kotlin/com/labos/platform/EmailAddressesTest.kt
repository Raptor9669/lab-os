package com.labos.platform

import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

@Verifies("REQ-IDEN-013")
internal class EmailAddressesTest {
    @Test
    fun `takes one mailbox at a domain, its domain in lower case`() {
        EmailAddresses.parse("  Invented.Patient+reports@Example.CO.IN ") shouldBe "Invented.Patient+reports@example.co.in"
        EmailAddresses.parse("o'neil@example.com") shouldBe "o'neil@example.com"
        listOf(
            "",
            "name",
            "name@",
            "@example.com",
            "name@example",
            "two@at@example.com",
            "a b@example.com",
            "name@-example.com",
            "a..b@example.com",
        )
            .forEach { EmailAddresses.parse(it) shouldBe null }
        EmailAddresses.isValid("a".repeat(64) + "@" + "b".repeat(185) + ".com") shouldBe true
        EmailAddresses.isValid("a".repeat(64) + "@" + "b".repeat(186) + ".com") shouldBe false
    }

    @Test
    fun `shows an address in part, its first letter and its domain`() {
        EmailAddresses.masked("invented.patient@example.com") shouldBe "i•••@example.com"
    }
}
