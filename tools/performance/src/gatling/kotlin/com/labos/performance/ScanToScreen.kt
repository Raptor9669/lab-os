package com.labos.performance

import io.gatling.javaapi.core.CoreDsl.atOnceUsers
import io.gatling.javaapi.core.CoreDsl.constantUsersPerSec
import io.gatling.javaapi.core.CoreDsl.details
import io.gatling.javaapi.core.CoreDsl.feed
import io.gatling.javaapi.core.CoreDsl.global
import io.gatling.javaapi.core.CoreDsl.scenario
import io.gatling.javaapi.core.Simulation
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Scan to screen (plan §6.6, guide §9.3, ADR-096): the desk first labels [SAMPLES] walk-ins' samples,
 * then scans them at [Target.scansPerSecond]. The lookup answers within 150 ms at the 95th
 * percentile, and no request fails.
 */
class ScanToScreen : Simulation() {
    private val desk = StaffSession.of("desk")
    private val lab = Lab.find(StaffSession.of("admin"))
    private val labelled = ConcurrentLinkedQueue<String>()

    private val labelling =
        scenario("label the samples to scan")
            .repeat(SAMPLES / LABELLERS)
            .on(Desk.walkIn(lab).exec { session -> session.also { labelled += it.getString("sampleId") } })

    /** Each scan takes one of the labelled samples, round and round. */
    private val samples =
        generateSequence { labelled.toList() }
            .flatMap { it.asSequence() }
            .map { mapOf<String, Any>("sampleId" to it) }
            .iterator()

    private val scanning = scenario("scan the samples").exec(feed(samples), Desk.scan())

    init {
        setUp(
            labelling
                .injectOpen(atOnceUsers(LABELLERS))
                .andThen(scanning.injectOpen(constantUsersPerSec(Target.scansPerSecond).during(Duration.ofMinutes(Target.minutes)))),
        ).protocols(Desk.protocol(desk))
            .assertions(
                global().failedRequests().count().shouldBe(0L),
                details(Desk.SCAN).responseTime().percentile(P95).lt(SCAN_P95_MS),
            )
    }

    private companion object {
        const val SAMPLES = 50
        const val LABELLERS = 5
        const val P95 = 95.0

        /** The lookup, at the 95th percentile (guide §9.3). */
        const val SCAN_P95_MS = 150
    }
}
