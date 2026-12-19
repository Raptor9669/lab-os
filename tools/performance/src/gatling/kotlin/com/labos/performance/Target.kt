package com.labos.performance

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isRegularFile

/**
 * Where the load goes, and how hard, from the environment (ADR-096). The defaults suit a developer's
 * machine with `./dev up`; staging sets them to the platform's targets.
 */
object Target {
    /** The server, as the staff web reaches it. */
    val baseUrl: String = env("LABOS_PERF_BASE_URL", "http://localhost:8080").trimEnd('/')

    /** The end-to-end tests' remembered sign-ins, from the repository's root: run their sign-in setup first. */
    val sessions: Path = Path.of(System.getProperty("labos.root", ".")).resolve(env("LABOS_PERF_SESSIONS", "web/e2e/.auth"))

    /** The site whose desk registers the visits, by its code. */
    val siteCode: String = env("LABOS_PERF_SITE", "MAIN")

    /** The tests each visit orders, by their codes; with none given, the lab's first active test by code. */
    val testCodes: List<String> = env("LABOS_PERF_TESTS", "").split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** New visits a second at the peak. */
    val visitsPerSecond: Double = env("LABOS_PERF_VISITS_PER_SECOND", "1").toDouble()

    /** How long the peak holds, after a ramp of a fifth as long. */
    val minutes: Long = env("LABOS_PERF_MINUTES", "1").toLong()

    /** Scans a second, against the samples the scan test labels first. */
    val scansPerSecond: Double = env("LABOS_PERF_SCANS_PER_SECOND", "10").toDouble()

    private fun env(
        name: String,
        default: String,
    ): String = System.getenv(name)?.takeIf { it.isNotBlank() } ?: default
}

/** A staff member's signed-in session, as the end-to-end tests remember it: its two cookies. */
data class StaffSession(
    val session: String,
    val xsrf: String,
) {
    override fun toString(): String = "StaffSession(…)"

    companion object {
        private val mapper = ObjectMapper()

        /** The remembered session of the demo staff member [username], such as `desk`. */
        fun of(username: String): StaffSession {
            val file = Target.sessions.resolve("$username.json")
            check(file.isRegularFile()) {
                "No remembered sign-in for $username at $file: run the end-to-end sign-in setup first " +
                    "(cd web/e2e && npx playwright test --project sign-in)"
            }
            val cookies = Files.newBufferedReader(file).use { mapper.readTree(it) }.path("cookies")

            fun cookie(name: String): String =
                checkNotNull(cookies.firstOrNull { it.path("name").asText() == name }?.path("value")?.asText()) {
                    "The remembered sign-in for $username has no $name cookie: sign in again"
                }
            return StaffSession(cookie(SESSION_COOKIE), cookie(XSRF_COOKIE))
        }

        const val SESSION_COOKIE = "LABOS_SESSION"
        const val XSRF_COOKIE = "XSRF-TOKEN"
        const val XSRF_HEADER = "X-XSRF-TOKEN"
    }
}

/** What the load needs from the lab before it starts: the desk's site and the tests it orders, by ID. */
data class Lab(
    val siteId: String,
    val testIds: List<String>,
) {
    companion object {
        private val client = HttpClient.newHttpClient()
        private val mapper = ObjectMapper()

        /** Looks the site and tests up by their codes, as [admin]. */
        fun find(admin: StaffSession): Lab {
            val sites = get(admin, "/api/v1/platform/sites").path("items")
            val site = sites.firstOrNull { it.path("code").asText() == Target.siteCode }
            val active = get(admin, "/api/v1/catalog/tests").path("items").filter { it.hasNonNull("activeVersion") }
            val byCode = active.associateBy { it.path("code").asText() }
            val codes = Target.testCodes.ifEmpty { listOfNotNull(byCode.keys.minOrNull()) }
            check(codes.isNotEmpty()) { "The lab has no active test to order" }
            val testIds = codes.map { code -> checkNotNull(byCode[code]?.path("id")?.asText()) { "The lab has no active test $code" } }
            return Lab(checkNotNull(site?.path("id")?.asText()) { "The lab has no site ${Target.siteCode}" }, testIds)
        }

        private fun get(
            staff: StaffSession,
            path: String,
        ): JsonNode {
            val request =
                HttpRequest
                    .newBuilder(URI.create(Target.baseUrl + path))
                    .header("Accept", "application/json")
                    .header("Cookie", "${StaffSession.SESSION_COOKIE}=${staff.session}")
                    .GET()
                    .build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            check(response.statusCode() == OK) {
                "GET $path answered ${response.statusCode()}: is the server up, and the sign-in still valid?"
            }
            return mapper.readTree(response.body())
        }

        private const val OK = 200
    }
}
