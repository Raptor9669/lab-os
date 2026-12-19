package com.labos.performance

import io.gatling.javaapi.core.CoreDsl.constantUsersPerSec
import io.gatling.javaapi.core.CoreDsl.forAll
import io.gatling.javaapi.core.CoreDsl.global
import io.gatling.javaapi.core.CoreDsl.rampUsersPerSec
import io.gatling.javaapi.core.CoreDsl.scenario
import io.gatling.javaapi.core.Simulation
import java.time.Duration

/**
 * The morning peak at the desk (ADR-096): walk-ins arriving at [Target.visitsPerSecond], each
 * registered, given a visit and labels, billed and paid. Every request answers within 500 ms at the
 * 95th percentile, and none fails.
 */
class MorningPeak : Simulation() {
    private val desk = StaffSession.of("desk")
    private val lab = Lab.find(StaffSession.of("admin"))
    private val walkIns = scenario("walk-ins at the desk").exec(Desk.walkIn(lab))
    private val peak = Duration.ofMinutes(Target.minutes)

    init {
        setUp(
            walkIns.injectOpen(
                rampUsersPerSec(RAMP_FROM).to(Target.visitsPerSecond).during(peak.dividedBy(RAMP_SHARE)),
                constantUsersPerSec(Target.visitsPerSecond).during(peak),
            ),
        ).protocols(Desk.protocol(desk))
            .assertions(
                global().failedRequests().count().shouldBe(0L),
                forAll().responseTime().percentile(P95).lt(DESK_P95_MS),
            )
    }

    private companion object {
        const val RAMP_FROM = 0.1
        const val RAMP_SHARE = 5L
        const val P95 = 95.0

        /** Each desk request, at the 95th percentile (ADR-096). */
        const val DESK_P95_MS = 500
    }
}
