package com.labos.labconnect.agent

import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.net.http.HttpClient
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import kotlin.system.exitProcess

private val log = LoggerFactory.getLogger("com.labos.labconnect.agent")

private const val USAGE = """Lab Connect, the agent that links a lab's analyzers and label printers to Lab OS.

  lab-connect enrol --server <url> --lab <lab ID> --code <code> [--home <folder>]
      Enrols this PC with the one-time code the lab admin made in Lab OS.
  lab-connect run [--home <folder>]
      Keeps the connection to Lab OS open, prints the jobs it sends, and talks to the lab's analyzers.

The folder defaults to LAB_CONNECT_HOME, or .lab-connect in the user's home folder."""

private const val EXIT_FAILED = 1
private const val EXIT_USAGE = 2

/** The agent's version, from its jar's manifest; `dev` when it runs from the build. */
internal val agentVersion: String = Agent::class.java.`package`?.implementationVersion ?: "dev"

fun main(args: Array<String>) {
    val command = args.firstOrNull()
    val options = options(args.drop(1)) ?: usage()
    val home = AgentHome(options["home"]?.let(Path::of) ?: defaultHome())
    when (command) {
        "enrol" -> enrol(home, options)
        "run" -> run(home)
        else -> usage()
    }
}

private fun enrol(
    home: AgentHome,
    options: Map<String, String>,
) {
    val server = options["server"]?.let(::uri) ?: usage()
    val lab = options["lab"] ?: usage()
    val code = options["code"] ?: usage()
    try {
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(CONNECT_SECONDS)).build().use { http ->
            val settings = Enrolment(http, home, Clock.systemUTC()).enrol(server, lab, code)
            println("Enrolled as device ${settings.deviceId} of ${settings.lab}. Start the agent with: lab-connect run")
        }
    } catch (failure: EnrolmentFailed) {
        fail(failure.message.orEmpty())
    } catch (failure: IOException) {
        fail("Couldn't reach $server: ${failure.message}")
    }
}

private fun run(home: AgentHome) {
    if (!home.enrolled) fail("This PC isn't enrolled yet. Run: lab-connect enrol --server <url> --lab <lab ID> --code <code>")
    val agent = Agent(home, TcpPrinters(), SystemPrintQueues(), Clock.systemUTC(), agentVersion)
    Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().name("lab-connect-stop").unstarted(agent::stop))
    log.info("Lab Connect {} starting, with its files in {}", agentVersion, home.directory)
    agent.run()
}

/** `--name value` pairs; null when they aren't. */
private fun options(args: List<String>): Map<String, String>? {
    if (args.size % 2 != 0) return null
    val pairs = args.chunked(2).map { (name, value) -> name to value }
    if (pairs.any { !it.first.startsWith("--") }) return null
    return pairs.associate { (name, value) -> name.removePrefix("--") to value }
}

private fun uri(text: String): URI? =
    try {
        URI(text.trimEnd('/')).takeIf { it.isAbsolute && it.host != null }
    } catch (_: URISyntaxException) {
        null
    }

private fun defaultHome(): Path =
    System.getenv("LAB_CONNECT_HOME")?.let(Path::of) ?: Path.of(System.getProperty("user.home"), ".lab-connect")

private fun usage(): Nothing {
    System.err.println(USAGE)
    exitProcess(EXIT_USAGE)
}

private fun fail(message: String): Nothing {
    System.err.println(message)
    exitProcess(EXIT_FAILED)
}

private const val CONNECT_SECONDS = 30L
