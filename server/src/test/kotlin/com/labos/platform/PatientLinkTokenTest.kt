package com.labos.platform

import com.labos.testkit.Verifies
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import java.util.HexFormat

@Verifies("REQ-SEC-008")
internal class PatientLinkTokenTest {
    private val tenant = TenantId.new()

    @Test
    fun `a token carries its tenant and 128 random bits, in 43 characters fit for a link`() {
        val token = PatientLinkToken.issue(tenant)

        token.value shouldMatch Regex("^[A-Za-z0-9_-]{43}$")
        token.tenantId shouldBe tenant
        PatientLinkToken.parse(token.value) shouldBe token
        PatientLinkToken.parse(token.value)?.tenantId shouldBe tenant
        PatientLinkToken.issue(tenant) shouldNotBe token
    }

    @Test
    fun `only the token's hash is kept, and its string form leaves the secret out`() {
        val token = PatientLinkToken.issue(tenant)

        token.hash shouldBe HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.value.toByteArray()))
        token.toString() shouldNotContain token.value
    }

    @Test
    fun `anything but the exact encoding of a token is refused`() {
        val token = PatientLinkToken.issue(tenant).value
        // The last character's two lowest bits are spare: flipping one decodes to the same bytes.
        val alphabet = ('A'..'Z') + ('a'..'z') + ('0'..'9') + '-' + '_'
        val spare = token.dropLast(1) + alphabet[alphabet.indexOf(token.last()) xor 1]

        listOf("", token.dropLast(1), token + "A", token.replaceRange(0, 1, "+"), token.replaceRange(0, 1, "="), spare)
            .forEach { PatientLinkToken.parse(it).shouldBeNull() }
    }
}
