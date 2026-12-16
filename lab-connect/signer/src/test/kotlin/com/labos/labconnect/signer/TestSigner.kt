package com.labos.labconnect.signer

import com.labos.labconnect.common.ChannelLoop
import com.labos.labconnect.common.ChannelTarget
import java.net.http.HttpClient
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.time.Clock
import kotlin.system.exitProcess

/**
 * The signing helper for end-to-end tests: the real one, with a PKCS #12 file for the DSC token,
 * issued in the signatory's registered name by the local signing PKI the development server trusts,
 * and an approver that types the PIN at once. Never for a lab: it is built from the test sources only.
 *
 *   lab-connect-test-signer pair --server <url> --lab <lab ID> --home <folder>
 *   lab-connect-test-signer run --home <folder> --name <registered name> --pki <signing-pki.p12>
 */
fun main(args: Array<String>) {
    val command = args.firstOrNull()
    val options =
        options(args.drop(1))
            ?: fail("Usage: pair --server <url> --lab <lab> --home <folder> | run --home <folder> --name <name> --pki <file>")
    val home = HelperHome(Path.of(options["home"] ?: fail("--home is required")))
    val clock = Clock.systemUTC()
    when (command) {
        "pair" -> {
            val server = options["server"]?.let(::uri) ?: fail("--server is required")
            HttpClient.newHttpClient().use { http ->
                val pairing = Pairing(http, home, clock)
                val started = pairing.start(server, options["lab"] ?: fail("--lab is required"))
                println("Pairing code: ${started.code}")
                System.out.flush()
                val settings = pairing.await(started)
                println("Paired as ${settings.deviceId}")
            }
        }

        "run" -> {
            val token =
                TestSigner.token(
                    home,
                    options["name"] ?: fail("--name is required"),
                    Path.of(options["pki"] ?: fail("--pki is required")),
                    clock,
                )
            Signer(token, TestSigner.AutoApprover, clock).use { signer ->
                val loop =
                    ChannelLoop(
                        target = { ChannelTarget(home.settings().channelUrl, home.credentials()) },
                        newSession = { outbox ->
                            SignerSession(outbox, signer, token, TestSigner.AutoApprover, home.credentials(), home::save, clock, "test")
                        },
                        clock = clock,
                    )
                Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().unstarted(loop::stop))
                loop.run()
            }
        }

        else -> {
            fail("Unknown command $command")
        }
    }
}

private fun fail(message: String): Nothing {
    System.err.println(message)
    exitProcess(1)
}

internal object TestSigner {
    private val PIN = "123456".toCharArray()
    private val PKI_PASSWORD = "labos-local-signing-pki".toCharArray()
    private const val ROOT = "root"

    /** The test token in [home]: made on first use, with a certificate in [name] from the PKI in [pki]. */
    fun token(
        home: HelperHome,
        name: String,
        pki: Path,
        clock: Clock,
    ): SigningToken {
        val file = home.directory.resolve("test-token.p12")
        if (!Files.exists(file)) {
            val store = KeyStore.getInstance("PKCS12").apply { Files.newInputStream(pki).use { load(it, PKI_PASSWORD) } }
            val root = store.getCertificate(ROOT) as X509Certificate
            val keys = TestTokens.newRsaKeys()
            val certificate = TestTokens.signatory(name, keys.public, store.getKey(ROOT, PKI_PASSWORD) as PrivateKey, root)
            TestTokens.write(file, keys, listOf(certificate, root), PIN)
        }
        return KeyStoreToken.file(file, PIN, clock)
    }

    /** Types the PIN at once, and prints what it is told. */
    object AutoApprover : Approver {
        override fun approve(prompt: SignPrompt): Approval {
            println("Signing ${prompt.reports} reports, checksum ${prompt.checksum}")
            return Approval.Approved(PIN.copyOf())
        }

        override fun tell(notice: Notice) {
            println("${notice.level}: ${notice.text}")
            System.out.flush()
        }
    }
}
