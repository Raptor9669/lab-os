package com.labos.consent.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.internal.app.RegistrationRecords
import com.labos.identity.PatientId
import com.labos.platform.IST
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.hasSize
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * How many of a lab's registrations have consent, day by day and by channel, and who has none
 * (REQ-CONS-011). Periods run from yesterday to tomorrow, so a test that crosses midnight in India
 * counts the same.
 */
@IntegrationTest
@Verifies("REQ-CONS-011")
internal class CoverageApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val scenes: ConsentScenes,
        private val records: RegistrationRecords,
    ) {
        private val today = LocalDate.now(IST)
        private val from = today.minusDays(1)
        private val until = today.plusDays(1)

        @Test
        fun `registrations count with consent by the channel of their first capture, and imported patients don't count`() {
            val scene = scenes.scene()
            scenes.consent(scene, listOf("testing-and-reporting"))
            scenes.consent(scene, listOf("testing-and-reporting", "reminders"))
            val byQr = registered(scene)
            scenes.answerByQr(byQr, listOf("testing-and-reporting"))
            val withoutConsent = scenes.register(scene.desk, mobile = null, labReference = "LIS/2027/0451")
            importPatient(scene)

            awaitRegistrations(scene, 3)
            mvc.get(COVERAGE) { period(scene.admin) }.andExpect {
                status { isOk() }
                jsonPath("$.from") { value(from.toString()) }
                jsonPath("$.until") { value(until.toString()) }
                jsonPath("$.registered") { value(3) }
                jsonPath("$.consented") { value(2) }
                jsonPath("$.days[*].day") { value(contains(from.toString(), today.toString(), until.toString())) }
                jsonPath("$.days[2].registered") { value(0) }
            }
            totals(scene) shouldBe mapOf("desk" to 1, "qr" to 1, "web" to 0)

            mvc.get(UNCONSENTED) { period(scene.admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items", hasSize<Any>(1))
                jsonPath("$.items[0].patientId") { value(withoutConsent.toString()) }
                jsonPath("$.items[0].patientNumber") { value("P00000003") }
                jsonPath("$.items[0].fullName") { value("Test Patient") }
                jsonPath("$.items[0].labReference") { value("LIS/2027/0451") }
                jsonPath("$.nextCursor") { doesNotExist() }
            }
        }

        @Test
        fun `a registration heard of twice counts once`() {
            val scene = scenes.scene()
            awaitRegistrations(scene, 1)

            scene.lab.asSystem { records.record(PatientId(scene.patient), Instant.now()) }

            mvc.get(COVERAGE) { period(scene.admin) }.andExpect { jsonPath("$.registered") { value(1) } }
        }

        @Test
        fun `patients without consent come newest first, a page at a time`() {
            val scene = scenes.scene()
            val second = scenes.register(scene.desk, mobile = null)
            val third = scenes.register(scene.desk, mobile = null)
            awaitRegistrations(scene, 3)

            val first =
                mvc
                    .get(UNCONSENTED) {
                        period(scene.admin)
                        param("limit", "2")
                    }.andExpect {
                        status { isOk() }
                        jsonPath("$.items[*].patientId") { value(contains(third.toString(), second.toString())) }
                        jsonPath("$.nextCursor") { exists() }
                    }.andReturn()
                    .response.contentAsString
            mvc
                .get(UNCONSENTED) {
                    period(scene.admin)
                    param("limit", "2")
                    param("cursor", JsonPath.read<String>(first, "$.nextCursor"))
                }.andExpect {
                    jsonPath("$.items[*].patientId") { value(contains(scene.patient.toString())) }
                    jsonPath("$.nextCursor") { doesNotExist() }
                }
            mvc
                .get(UNCONSENTED) {
                    period(scene.admin)
                    param("cursor", "not-a-cursor")
                }.andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("CONSENT_COVERAGE_CURSOR_INVALID") }
                }
        }

        @Test
        fun `a period ends on or after its first day, and lasts a year at most`() {
            val scene = scenes.scene()

            mvc
                .get(COVERAGE) {
                    with(scene.admin)
                    param("from", "2028-01-02")
                    param("until", "2028-01-01")
                }.andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("CONSENT_COVERAGE_PERIOD_INVALID") }
                    jsonPath("$.errors[0].field") { value("until") }
                    jsonPath("$.errors[0].code") { value("BeforeFrom") }
                }
            mvc
                .get(UNCONSENTED) {
                    with(scene.admin)
                    param("from", "2028-01-01")
                    param("until", "2029-01-01")
                }.andExpect {
                    status { isBadRequest() }
                    jsonPath("$.errors[0].code") { value("TooLong") }
                }
            // 2028 is a leap year: all 366 of its days make one period.
            mvc
                .get(COVERAGE) {
                    with(scene.admin)
                    param("from", "2028-01-01")
                    param("until", "2028-12-31")
                }.andExpect {
                    status { isOk() }
                    jsonPath("$.days", hasSize<Any>(366))
                    jsonPath("$.registered") { value(0) }
                }
        }

        @Test
        fun `the lab admin and the quality manager see the coverage of their own lab only`() {
            val scene = scenes.scene()
            val other = scenes.scene()
            scenes.register(other.desk, mobile = null)
            awaitRegistrations(scene, 1)
            awaitRegistrations(other, 2)
            val quality = scenes.staff(scene.lab, StandardRole.QUALITY_MANAGER)

            mvc.get(COVERAGE) { period(quality) }.andExpect {
                status { isOk() }
                jsonPath("$.registered") { value(1) }
            }
            mvc.get(UNCONSENTED) { period(quality) }.andExpect {
                jsonPath("$.items[*].patientId") { value(contains(scene.patient.toString())) }
            }
            mvc.get(COVERAGE) { period(scene.desk) }.andExpect { status { isForbidden() } }
            mvc.get(UNCONSENTED) { period(scene.desk) }.andExpect { status { isForbidden() } }
        }

        private fun MockHttpServletRequestDsl.period(staff: RequestPostProcessor) {
            with(staff)
            param("from", from.toString())
            param("until", until.toString())
        }

        /** Another patient in [scene]'s lab, registered with a number of their own. */
        private fun registered(scene: ConsentScene): ConsentScene {
            val mobile = scenes.nextPerson().mobile
            return scene.copy(patient = scenes.register(scene.desk, mobile), mobile = mobile)
        }

        /** The lab admin imports one patient from the lab's LIS. */
        private fun importPatient(scene: ConsentScene) {
            val csv = "lab_reference,full_name,sex,age_years\nLIS-${UUID.randomUUID().toString().take(8)},Test Patient,F,40\n"
            mvc
                .post("/api/v1/identity/patient-imports") { scenes.sendJson(this, scene.admin, mapOf("csv" to csv)) }
                .andExpect {
                    status { isOk() }
                    jsonPath("$.added") { value(1) }
                }
        }

        /** Waits until consent has heard of [count] registrations in [scene]'s lab: it hears of them after they commit. */
        private fun awaitRegistrations(
            scene: ConsentScene,
            count: Int,
        ) {
            await().atMost(DELIVERY).untilAsserted {
                mvc.get(COVERAGE) { period(scene.admin) }.andExpect { jsonPath("$.registered") { value(count) } }
            }
        }

        /** Patients with consent in the period, by the channel of their first capture. */
        private fun totals(scene: ConsentScene): Map<String, Int> {
            val body = mvc.get(COVERAGE) { period(scene.admin) }.andReturn().response.contentAsString
            return CHANNELS.associateWith { channel -> JsonPath.read<List<Int>>(body, "$.days[*].$channel").sum() }
        }

        private companion object {
            const val COVERAGE = "/api/v1/consent/coverage"
            const val UNCONSENTED = "$COVERAGE/patients-without-consent"
            val CHANNELS = listOf("desk", "qr", "web")
            val DELIVERY: Duration = Duration.ofSeconds(10)
        }
    }
