package com.labos.performance

import io.gatling.javaapi.core.ChainBuilder
import io.gatling.javaapi.core.CoreDsl.StringBody
import io.gatling.javaapi.core.CoreDsl.exec
import io.gatling.javaapi.core.CoreDsl.jsonPath
import io.gatling.javaapi.http.HttpDsl.http
import io.gatling.javaapi.http.HttpDsl.status
import io.gatling.javaapi.http.HttpProtocolBuilder
import java.util.Locale
import kotlin.random.Random

/** The front desk's work as the staff web does it, through the API (implementation guide §9.3). */
object Desk {
    /**
     * JSON over HTTP to the server as the staff web sends it, signed in as [staff]: every virtual user
     * sends the remembered session's cookies and CSRF token, which stay the same for the whole run.
     */
    fun protocol(staff: StaffSession): HttpProtocolBuilder =
        http
            .baseUrl(Target.baseUrl)
            .acceptHeader("application/json")
            .contentTypeHeader("application/json")
            .header("Cookie", "${StaffSession.SESSION_COOKIE}=${staff.session}; ${StaffSession.XSRF_COOKIE}=${staff.xsrf}")
            .header(StaffSession.XSRF_HEADER, staff.xsrf)

    /**
     * A walk-in: an invented patient registered, a visit for [lab]'s tests, its labels made, the
     * bill made and paid in cash. Leaves the visit's first sample ID in `sampleId`.
     */
    fun walkIn(lab: Lab): ChainBuilder =
        exec { session -> session.set("patientName", inventedName()) }
            .exec(
                http("register a patient")
                    .post("/api/v1/identity/patients")
                    .header(IDEMPOTENCY_KEY, "#{randomUuid()}")
                    .body(StringBody("""{"fullName":"#{patientName}","sex":"female","birth":{"age":{"value":34,"unit":"years"}}}"""))
                    .check(status().shouldBe(CREATED), jsonPath("$.id").saveAs("patientId")),
            ).exec(
                http("make a visit")
                    .post("/api/v1/orders/visits")
                    .header(IDEMPOTENCY_KEY, "#{randomUuid()}")
                    .body(
                        StringBody(
                            """{"siteId":"${lab.siteId}","patientId":"#{patientId}","priority":"routine",""" +
                                """"testIds":[${lab.testIds.joinToString(",") { "\"$it\"" }}]}""",
                        ),
                    ).check(status().shouldBe(CREATED), jsonPath("$.id").saveAs("visitId")),
            ).exec(
                http("make its labels")
                    .post("/api/v1/specimen/specimens")
                    .header(IDEMPOTENCY_KEY, "#{randomUuid()}")
                    .body(StringBody("""{"visitId":"#{visitId}"}"""))
                    .check(status().shouldBe(CREATED), jsonPath("$.items[0].sampleId").saveAs("sampleId")),
            ).exec(
                http("make the bill")
                    .post("/api/v1/billing/bills")
                    .header(IDEMPOTENCY_KEY, "#{randomUuid()}")
                    .body(StringBody("""{"visitId":"#{visitId}"}"""))
                    .check(status().shouldBe(CREATED), jsonPath("$.id").saveAs("billId"), jsonPath("$.duePaise").saveAs("duePaise")),
            ).exec(
                http("take cash")
                    .post("/api/v1/billing/bills/#{billId}/payments")
                    .header(IDEMPOTENCY_KEY, "#{randomUuid()}")
                    .body(StringBody("""{"method":"cash","amountPaise":#{duePaise}}"""))
                    .check(status().shouldBe(CREATED)),
            )

    /** Scans [sample]'s barcode: the lookup behind scan to screen (guide §9.3). */
    fun scan(): ChainBuilder =
        exec(
            http(SCAN)
                .get("/api/v1/specimen/specimens")
                .queryParam("sampleId", "#{sampleId}")
                .check(status().shouldBe(OK), jsonPath("$.items[0].sampleId").isEL("#{sampleId}")),
        )

    /** The request scan to screen is measured by. */
    const val SCAN = "scan a sample"

    /** An invented name: two words of letters, never a real patient's (CLAUDE.md, libs/testkit). */
    private fun inventedName(): String {
        fun word() =
            (1..LETTERS)
                .map { 'a' + Random.nextInt(ALPHABET) }
                .joinToString("")
                .replaceFirstChar { it.titlecase(Locale.ROOT) }
        return "Load ${word()}"
    }

    private const val IDEMPOTENCY_KEY = "Idempotency-Key"
    private const val OK = 200
    private const val CREATED = 201
    private const val LETTERS = 10
    private const val ALPHABET = 26
}
