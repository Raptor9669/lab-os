package com.labos.labconnect.signer

import com.labos.connect.protocol.DeclineReason
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.security.Security
import java.security.Signature
import java.time.Clock
import java.util.concurrent.TimeUnit

/**
 * The helper with a real PKCS #11 token: SoftHSM2 standing in for a DSC token, driven through its
 * library as a token maker's is (ADR-049). CI installs SoftHSM2 and sets [LIBRARY] and
 * `SOFTHSM2_CONF`, so it runs there on every change; on a machine without SoftHSM2 it is skipped.
 */
@EnabledIfEnvironmentVariable(named = Pkcs11TokenTest.LIBRARY, matches = ".+")
@Verifies("REQ-REPT-010")
internal class Pkcs11TokenTest {
    private val library = Path.of(System.getenv(LIBRARY))
    private val clock = Clock.systemUTC()

    @Test
    fun `the helper finds the certificate on the token, signs only with its PIN, and says when the PIN is wrong`() {
        val keys = TestTokens.newRsaKeys()
        val ca = TestTokens.ca()
        val certificate = TestTokens.signatory("FIXTURE SIGNATORY", keys.public, ca.first, ca.second)
        initToken()
        // Puts the key and certificate on the token, as a CA does when it issues a DSC.
        val config =
            """
            --name=LabOSTokenSetup
            library=$library
            slotListIndex=0
            """.trimIndent()
        val provider = Security.getProvider("SunPKCS11").configure(config)
        KeyStore.getInstance("PKCS11", provider).apply {
            load(null, PIN)
            setKeyEntry("signatory", keys.private, PIN, arrayOf(certificate, ca.second))
        }

        val token = KeyStoreToken.pkcs11(library, clock)
        token.certificates().map { it.first() } shouldBe listOf(certificate)
        val data = listOf(byteArrayOf(1, 2, 3), byteArrayOf(4))
        token.sign(certificate, data, PIN).zip(data).forEach { (value, bytes) ->
            Signature.getInstance("SHA256withRSA").run {
                initVerify(certificate.publicKey)
                update(bytes)
                verify(value)
            } shouldBe true
        }
        shouldThrow<TokenFailure> { token.sign(certificate, data, "000000".toCharArray()) }.reason shouldBe DeclineReason.PIN_REFUSED
        val other = TestTokens.signatory("SOMEONE ELSE", TestTokens.newRsaKeys().public, ca.first, ca.second)
        shouldThrow<TokenFailure> { token.sign(other, data, PIN) }.reason shouldBe DeclineReason.CERTIFICATE_NOT_FOUND
    }

    @Test
    fun `a library that isn't there is no token`() {
        val token = KeyStoreToken.pkcs11(Path.of("/nonexistent/libtoken.so"), clock)
        shouldThrow<TokenFailure> { token.certificates() }.reason shouldBe DeclineReason.NO_TOKEN
    }

    /** A fresh token in the folder `SOFTHSM2_CONF` names, with the test's PIN. */
    private fun initToken() {
        val config = Path.of(checkNotNull(System.getenv("SOFTHSM2_CONF")) { "SOFTHSM2_CONF names SoftHSM2's configuration" })
        val tokens = config.resolveSibling("tokens")
        Files.createDirectories(tokens)
        Files.writeString(
            config,
            """
            directories.tokendir = $tokens
            objectstore.backend = file
            log.level = ERROR
            """.trimIndent(),
        )
        val init =
            ProcessBuilder("softhsm2-util", "--init-token", "--free", "--label", "labos-test", "--pin", String(PIN), "--so-pin", "87654321")
                .inheritIO()
                .start()
        check(init.waitFor(INIT_SECONDS, TimeUnit.SECONDS) && init.exitValue() == 0) { "softhsm2-util couldn't make a token" }
    }

    companion object {
        const val LIBRARY = "LABOS_SOFTHSM2_LIBRARY"
        private const val INIT_SECONDS = 30L
        private val PIN = "123456".toCharArray()
    }
}
