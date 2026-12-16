package com.labos.labconnect.signer

import com.labos.labconnect.common.ChannelLoop
import com.labos.labconnect.common.ChannelTarget
import org.slf4j.LoggerFactory
import java.awt.GraphicsEnvironment
import java.net.URI
import java.net.URISyntaxException
import java.net.http.HttpClient
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import kotlin.system.exitProcess

private val log = LoggerFactory.getLogger("com.labos.labconnect.signer")

private const val USAGE = """Lab OS signing helper: signs the reports a signatory authorises in Lab OS, with their DSC token.

  lab-connect-signer token --library <path> [--home <folder>]
      Chooses the PKCS #11 library the token's maker installed with it.
  lab-connect-signer pair --server <url> --lab <lab ID> [--home <folder>]
      Shows a one-time code to enter on Lab OS's Signing helper page, and waits until it is.
  lab-connect-signer run [--home <folder>]
      Keeps the connection to Lab OS open, and asks for the token's PIN for each batch to sign.
      Pairs first, in a window, if the helper isn't paired yet.

The folder defaults to LAB_CONNECT_SIGNER_HOME, or .lab-connect-signer in the user's home folder."""

private const val EXIT_FAILED = 1
private const val EXIT_USAGE = 2
private const val CONNECT_SECONDS = 30L

/** The helper's version, from its jar's manifest; `dev` when it runs from the build. */
internal val helperVersion: String = Signer::class.java.`package`?.implementationVersion ?: "dev"

fun main(args: Array<String>) {
    val command = args.firstOrNull()
    val options = options(args.drop(1)) ?: usage()
    val home = HelperHome(options["home"]?.let(Path::of) ?: defaultHome())
    when (command) {
        "token" -> token(home, options)
        "pair" -> pair(home, options)
        "run" -> run(home)
        else -> usage()
    }
}

private fun token(
    home: HelperHome,
    options: Map<String, String>,
) {
    val library = options["library"]?.let(Path::of) ?: usage()
    if (!Files.isRegularFile(library)) fail("There is no library at $library")
    home.useToken(TokenSettings(library.toAbsolutePath().toString()))
    println("The helper will use the token that $library drives")
}

private fun pair(
    home: HelperHome,
    options: Map<String, String>,
) {
    val server = options["server"]?.let(::uri) ?: usage()
    val lab = options["lab"] ?: usage()
    try {
        http().use { client ->
            val pairing = Pairing(client, home, Clock.systemUTC())
            val started = pairing.start(server, lab)
            println("Pairing code: ${started.code}")
            println("On Lab OS, open Signing helper and enter this code. It works for 10 minutes.")
            val settings = pairing.await(started)
            println("Paired as signing helper ${settings.deviceId} of ${settings.lab}. Start it with: lab-connect-signer run")
        }
    } catch (failure: PairingFailed) {
        fail(failure.message.orEmpty())
    }
}

private fun run(home: HelperHome) {
    if (GraphicsEnvironment.isHeadless()) fail("The signing helper asks for the token's PIN in a window: run it on the signatory's desktop")
    val library = home.token()?.library ?: fail("Choose the token's library first: lab-connect-signer token --library <path>")
    val clock = Clock.systemUTC()
    if (!home.paired) {
        http().use { client -> PairingWindow(Pairing(client, home, clock)).pair() } ?: fail("The helper wasn't paired")
    }
    var loop: ChannelLoop<SignerSession>? = null
    val approver = DesktopApprover(clock) { loop?.stop() }
    approver.show()
    val token = KeyStoreToken.pkcs11(Path.of(library), clock)
    Signer(token, approver, clock).use { signer ->
        val channel =
            ChannelLoop(
                target = { ChannelTarget(home.settings().channelUrl, home.credentials()) },
                newSession = { outbox ->
                    SignerSession(outbox, signer, token, approver, home.credentials(), home::save, clock, helperVersion)
                },
                clock = clock,
            )
        loop = channel
        Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().name("lab-connect-signer-stop").unstarted(channel::stop))
        log.info("Lab OS signing helper {} starting, with its files in {}", helperVersion, home.directory)
        channel.run()
    }
    exitProcess(0)
}

private fun http(): HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(CONNECT_SECONDS)).build()

/** `--name value` pairs; null when they aren't. */
internal fun options(args: List<String>): Map<String, String>? {
    if (args.size % 2 != 0) return null
    val pairs = args.chunked(2).map { (name, value) -> name to value }
    if (pairs.any { !it.first.startsWith("--") }) return null
    return pairs.associate { (name, value) -> name.removePrefix("--") to value }
}

internal fun uri(text: String): URI? =
    try {
        URI(text.trimEnd('/')).takeIf { it.isAbsolute && it.host != null }
    } catch (_: URISyntaxException) {
        null
    }

private fun defaultHome(): Path =
    System.getenv("LAB_CONNECT_SIGNER_HOME")?.let(Path::of) ?: Path.of(System.getProperty("user.home"), ".lab-connect-signer")

private fun usage(): Nothing {
    System.err.println(USAGE)
    exitProcess(EXIT_USAGE)
}

private fun fail(message: String): Nothing {
    System.err.println(message)
    exitProcess(EXIT_FAILED)
}
