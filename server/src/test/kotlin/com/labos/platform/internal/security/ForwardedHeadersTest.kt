package com.labos.platform.internal.security

import com.labos.test.IntegrationTest
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.web.server.LocalServerPort
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/**
 * What the server believes of the headers a load balancer adds (ADR-107). Tomcat reads them before
 * the application does, so these requests go to the server itself, from a trusted proxy's address.
 */
@IntegrationTest
@Verifies("REQ-SEC-011")
class ForwardedHeadersTest
    @Autowired
    constructor(
        @param:LocalServerPort private val port: Int,
    ) {
        @Test
        fun `a client can't choose the address its rate limits count`() {
            // The client writes a new first entry each time; the load balancer adds the last, the one it saw.
            // The limit refills as it goes, so it is reached some time after its number of tries.
            val answers = generateSequence(1) { it + 1 }.take(2 * PAGES_A_MINUTE).map { open(forwardedFor = "198.51.100.$it, $CLIENT") }

            answers.first { it != NOT_FOUND } shouldBe TOO_MANY_REQUESTS
            open(forwardedFor = OTHER_CLIENT) shouldBe NOT_FOUND
        }

        @Test
        fun `a client can't name the host that answers it`() {
            // The staff web's host serves the health check, and the ops console's never does (ADR-035).
            status(HEALTH, "X-Forwarded-For" to CLIENT, "X-Forwarded-Host" to OPS_HOST) shouldBe OK
        }

        /** Opens the verification page of a report no lab signed. */
        private fun open(forwardedFor: String): Int = status(VERIFICATION, "X-Forwarded-For" to forwardedFor)

        private fun status(
            path: String,
            vararg headers: Pair<String, String>,
        ): Int {
            val request = HttpRequest.newBuilder(URI.create("http://localhost:$port$path"))
            headers.forEach { (name, value) -> request.header(name, value) }
            return HTTP.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode()
        }

        private companion object {
            val HTTP: HttpClient = HttpClient.newHttpClient()
            val VERIFICATION = "/r/" + "A".repeat(43)
            const val HEALTH = "/actuator/health/liveness"
            const val OPS_HOST = "ops.labos.test"

            /** The verification page's own limit for an address. */
            const val PAGES_A_MINUTE = 120
            const val CLIENT = "203.0.113.40"
            const val OTHER_CLIENT = "203.0.113.41"
            const val OK = 200
            const val NOT_FOUND = 404
            const val TOO_MANY_REQUESTS = 429
        }
    }
