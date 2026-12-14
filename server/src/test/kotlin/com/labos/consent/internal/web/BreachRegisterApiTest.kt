package com.labos.consent.internal.web

import com.labos.consent.events.BreachRecorded
import com.labos.consent.internal.web.BreachScenes.Companion.BREACHES
import com.labos.consent.internal.web.BreachScenes.Companion.PERSONAL
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/** The breach register: anyone on staff reports, the lab admin assesses, records each duty and closes (ADR-034). */
@IntegrationTest
@RecordApplicationEvents
@Verifies("REQ-CONS-008")
internal class BreachRegisterApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val scenes: ConsentScenes,
        private val breaches: BreachScenes,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        fun `anyone on staff reports an incident, which opens with CERT-In due six hours after the lab became aware of it`() {
            val scene = scenes.scene()
            val technologist = scenes.staff(scene.lab, StandardRole.TECHNOLOGIST)

            val reported =
                breaches.report(technologist).andExpect {
                    status { isCreated() }
                    header { string("Location", startsWith("$BREACHES/")) }
                    header { string("ETag", "\"0\"") }
                    jsonPath("$.state") { value("open") }
                    jsonPath("$.drill") { value(false) }
                    jsonPath("$.assessment") { doesNotExist() }
                    jsonPath("$.obligations[*].type") { value(contains("cert_in", "board_intimation", "patients", "board_report")) }
                    jsonPath("$.obligations[*].status") { value(contains("due", "due", "due", "due")) }
                    jsonPath("$.patients.total") { value(0) }
                    jsonPath("$.timeline[*].kind") { value(contains("reported")) }
                }
            val awareAt = reported.instant("$.awareAt")
            reported.instant("$.obligations[0].dueAt") shouldBe awareAt + Duration.ofHours(6)
            reported.instant("$.obligations[3].dueAt") shouldBe awareAt + Duration.ofHours(72)

            val id = reported.id()
            events.stream(BreachRecorded::class.java).filter { it.breachId == id }.map { it.drill }.toList() shouldContainExactly
                listOf(false)
            scenes.audited(scene.lab).map { it.first } shouldContain "consent.breach.reported"

            // Only the lab admin sees the register, and only the lab admin reports a drill.
            mvc.get(BREACHES) { with(technologist) }.andExpect { status { isForbidden() } }
            breaches.get(technologist, id).andExpect { status { isForbidden() } }
            breaches.report(technologist, drill = true).andExpect { status { isForbidden() } }
            mvc.get(BREACHES) { with(scene.admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].id") { value(contains(id.toString())) }
            }
            breaches.get(scenes.scene().admin, id).andExpect { status { isNotFound() } }
        }

        @Test
        fun `a duty past its time limit is overdue`() {
            val scene = scenes.scene()
            val id = breaches.reported(scene.admin, ago = Duration.ofHours(73))

            breaches.get(scene.admin, id).andExpect {
                jsonPath("$.obligations[*].status") { value(contains("overdue", "due", "due", "overdue")) }
            }
        }

        @Test
        fun `a report with a time in the future, or ending before it began, is refused with each field named`() {
            val scene = scenes.scene()
            val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)

            breaches
                .report(
                    scene.desk,
                    ago = Duration.ofHours(-1),
                    extra =
                        mapOf(
                            "summary" to " ",
                            "occurredFrom" to "${now - Duration.ofHours(2)}",
                            "occurredUntil" to "${now - Duration.ofHours(3)}",
                        ),
                ).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("CONSENT_BREACH_INVALID") }
                    jsonPath("$.errors[*].field") { value(contains("summary", "awareAt", "occurredUntil")) }
                    jsonPath("$.errors[*].code") { value(contains("Required", "Future", "BeforeStart")) }
                }
        }

        @Test
        fun `each assessment is a new version, made only on the latest, and a personal data breach names its data, scale and impact`() {
            val scene = scenes.scene()
            val id = breaches.reported(scene.desk)

            breaches.assess(scene.admin, id, 0, PERSONAL - "data" - "affectedEstimate" - "impact").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[*].field") { value(contains("data", "affectedEstimate", "impact")) }
            }
            breaches.assess(scene.admin, id, 0).andExpect {
                status { isOk() }
                header { string("ETag", "\"1\"") }
                jsonPath("$.assessment.version") { value(1) }
                jsonPath("$.assessment.data") { value(contains("identity", "contact")) }
                jsonPath("$.obligations[0].status") { value("not_required") }
            }
            breaches.assess(scene.admin, id, 0).andExpect {
                status { isPreconditionFailed() }
                jsonPath("$.code") { value("PLATFORM_STALE_VERSION") }
            }
            breaches.assess(scene.admin, id, 1, PERSONAL + ("certIn" to true)).andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.obligations[0].status") { value("due") }
                jsonPath("$.timeline[*].kind") { value(contains("reported", "assessed", "assessed")) }
                jsonPath("$.timeline[*].version") { value(contains(1, 2)) }
            }
            breaches.assess(scene.desk, id, 2).andExpect { status { isForbidden() } }
        }

        @Test
        fun `an incident that isn't a personal data breach closes once CERT-In has been told, and then changes no more`() {
            val scene = scenes.scene()
            val id = breaches.assessed(scene.admin, mapOf("personalData" to false, "certIn" to true, "kind" to "malware"))

            breaches.get(scene.admin, id).andExpect {
                jsonPath("$.obligations[*].status") { value(contains("due", "not_required", "not_required", "not_required")) }
            }
            breaches.close(scene.admin, id).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_BREACH_OBLIGATIONS_OUTSTANDING") }
            }
            breaches.notified(scene.admin, id, "cert_in", reference = "CERTIN-2026-0042").andExpect {
                status { isOk() }
                jsonPath("$.obligations[0].status") { value("done") }
                jsonPath("$.obligations[0].reference") { value("CERTIN-2026-0042") }
            }
            breaches.notified(scene.admin, id, "cert_in").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_BREACH_OBLIGATION_DONE") }
            }
            breaches.notified(scene.admin, id, "board_intimation").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_BREACH_NOT_REQUIRED") }
            }
            breaches.close(scene.admin, id, lessons = " ").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("lessons") }
            }
            breaches.close(scene.admin, id).andExpect {
                status { isOk() }
                jsonPath("$.state") { value("closed") }
                jsonPath("$.closure.lessons") { value("Desk laptops stay in the lab.") }
            }

            mvc
                .post("$BREACHES/$id/notes") { scenes.sendJson(this, scene.admin, mapOf("text" to "Too late.")) }
                .andExpect {
                    status { isUnprocessableContent() }
                    jsonPath("$.code") { value("CONSENT_BREACH_CLOSED") }
                }
            mvc.get(BREACHES) { with(scene.admin) }.andExpect { jsonPath("$.items[*].id") { value(not(hasItem(id.toString()))) } }
            mvc.get("$BREACHES?state=closed") {
                with(scene.admin)
            }.andExpect { jsonPath("$.items[*].id") { value(contains(id.toString())) } }
            scenes.audited(scene.lab).map { it.first }.filter { it.startsWith("consent.breach") } shouldContainExactly
                listOf("consent.breach.reported", "consent.breach.assessed", "consent.breach.notified", "consent.breach.closed")
        }

        @Test
        fun `the Board is intimated, then sent its report by the time it allowed, and each notice is kept as it was sent`() {
            val scene = scenes.scene()
            val id = breaches.assessed(scene.admin)

            breaches.notice(scene.admin, id, "board_report").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_BREACH_BOARD_NOT_INTIMATED") }
            }
            breaches.notice(scene.admin, id, "board_intimation").andExpect {
                status { isOk() }
                jsonPath("$.sent") { value(false) }
                jsonPath("$.language") { value("en") }
                jsonPath("$.title") { value("Intimation of a personal data breach") }
                jsonPath("$.sections[*].heading") { value(hasItem("Likely impact")) }
            }
            breaches.notified(scene.admin, id, "board_intimation", reference = "DPB/2026/17").andExpect {
                status { isOk() }
                jsonPath("$.obligations[1].status") { value("done") }
            }
            val intimation = breaches.notice(scene.admin, id, "board_intimation").andExpect { jsonPath("$.sent") { value(true) } }
            intimation.string("$.text") shouldContain "Demo Diagnostics Private Limited, 12 Fixture Road, Pune, intimates"
            intimation.string("$.text") shouldContain "About 40 Data Principals may be affected."

            // The report needs the facts and the remedial measures, which the first assessment left out.
            breaches.notified(scene.admin, id, "board_report").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_BREACH_REPORT_INCOMPLETE") }
            }
            val awareAt = breaches.get(scene.admin, id).instant("$.awareAt")
            val extend = { hours: Long ->
                mvc.post("$BREACHES/$id/board-extension") {
                    scenes.sendJson(this, scene.admin, mapOf("until" to "${awareAt + Duration.ofHours(hours)}", "reference" to "DPB/EXT/3"))
                }
            }
            extend(48).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].code") { value("TooEarly") }
            }
            extend(120).andExpect { status { isOk() } }.instant("$.obligations[3].dueAt") shouldBe awareAt + Duration.ofHours(120)

            breaches
                .assess(
                    scene.admin,
                    id,
                    1,
                    PERSONAL + ("facts" to "Found on the train by a guard.") + ("remedial" to "Laptops are now chained."),
                )
                .andExpect { status { isOk() } }
            breaches.notified(scene.admin, id, "board_report", reference = "DPB/2026/17/R").andExpect {
                status { isOk() }
                jsonPath("$.obligations[3].status") { value("done") }
            }
            val report = breaches.notice(scene.admin, id, "board_report").andExpect { jsonPath("$.sent") { value(true) } }
            report.string("$.text") shouldContain "Found on the train by a guard."
            report.string("$.text") shouldContain "No Data Principal has been told yet."
            extend(130).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_BREACH_OBLIGATION_DONE") }
            }
        }
    }
