package com.labos.consent.internal.web

import com.labos.consent.Consents
import com.labos.consent.events.ConsentGiven
import com.labos.consent.events.ConsentWithdrawn
import com.labos.consent.internal.db.jooq.Tables.CONSENT_RECORD
import com.labos.identity.PatientId
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestMessages
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.startsWith
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import java.util.UUID

@IntegrationTest
@RecordApplicationEvents
@Verifies("REQ-CONS-003")
internal class ConsentCaptureApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val scenes: ConsentScenes,
        private val tenants: TestTenants,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
        private val messages: TestMessages,
        private val consents: Consents,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        fun `the desk sends a code to a number on the record, and records the choices it vouches for`() {
            val scene = scene()
            val technologist = staff(scene.lab, StandardRole.TECHNOLOGIST)

            val check =
                sendCode(scene, language = "hi")
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.channel") { value("sms") }
                        jsonPath("$.mobileLastFour") { value(scene.mobile.takeLast(4)) }
                    }.id()
            val sent = messages.sentTo(scene.mobile).first()
            sent.template shouldBe "consent.mobile-check"
            sent.language shouldBe "hi"
            sent.text shouldContain "Demo Diagnostics में अपनी गोपनीयता"

            capture(scene, choices(check, messages.latestCode(scene.mobile), listOf("testing-and-reporting", "reminders"), "hi"))
                .andExpect {
                    status { isCreated() }
                    header { string("Location", startsWith("/api/v1/consent/patients/${scene.patient}/captures/")) }
                    jsonPath("$.noticeVersion") { value(1) }
                    jsonPath("$.language") { value("hi") }
                    jsonPath("$.channel") { value("desk") }
                    jsonPath("$.choices[*].purpose") {
                        value(contains("testing-and-reporting", "report-by-sms", "reminders", "report-by-whatsapp", "report-by-email"))
                    }
                    jsonPath("$.choices[*].given") { value(contains(true, false, true, false, false)) }
                }
            mvc.get("$PATIENTS/${scene.patient}") { with(technologist) }.andExpect {
                status { isOk() }
                jsonPath("$.purposes[*].purpose") {
                    value(contains("testing-and-reporting", "report-by-sms", "reminders", "report-by-whatsapp", "report-by-email"))
                }
                jsonPath("$.purposes[*].status") { value(contains("given", "declined", "given", "declined", "declined")) }
                jsonPath("$.purposes[0].noticeVersion") { value(1) }
                jsonPath("$.lastCapture.mobileLastFour") { value(scene.mobile.takeLast(4)) }
            }

            val receipt = messages.sentTo(scene.mobile).first()
            receipt.template shouldBe "consent.receipt"
            receipt.text shouldContain "इन्हें देखने या सहमति वापस लेने के लिए खोलें: https://patient.example.invalid/p/"
            scene.has("reminders") shouldBe true
            scene.has("report-by-sms") shouldBe false
            given(scene) shouldContainExactly listOf(listOf("testing-and-reporting", "reminders"))
            audited(scene.lab) shouldContainExactly
                listOf("consent.notice.published", "consent.mobile-check.sent", "consent.capture.recorded")
        }

        @Test
        fun `a wrong code counts, five lock the code, and an expired code needs a new one`() {
            val scene = scene()
            val check = sendCode(scene).id()
            val code = messages.latestCode(scene.mobile)
            val wrong = if (code == "000000") "000001" else "000000"

            repeat(5) {
                capture(scene, choices(check, wrong)).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("CONSENT_CODE_WRONG") }
                }
            }
            capture(scene, choices(check, code)).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_CODE_LOCKED") }
            }

            val later = sendCode(scene).id()
            TestDatabase.executeAsOwner(
                "update consent.mobile_check set sent_at = sent_at - interval '11 minutes', " +
                    "expires_at = expires_at - interval '11 minutes' where id = '$later'",
            )
            capture(scene, choices(later, messages.latestCode(scene.mobile))).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_CODE_EXPIRED") }
            }
            scene.has("testing-and-reporting") shouldBe false
        }

        @Test
        fun `each code backs one capture, and a retried capture records once`() {
            val scene = scene()
            val check = sendCode(scene).id()
            val code = messages.latestCode(scene.mobile)
            val key = UUID.randomUUID()

            val first = capture(scene, choices(check, code), key).andExpect { status { isCreated() } }.id()
            capture(scene, choices(check, code), key).andExpect {
                status { isCreated() }
                header { string("Idempotent-Replayed", "true") }
                jsonPath("$.id") { value(first.toString()) }
            }
            capture(scene, choices(check, code)).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_CODE_USED") }
            }
            mvc.get("$PATIENTS/${scene.patient}/captures/$first") { with(scene.desk) }.andExpect {
                status { isOk() }
                jsonPath("$.choices[*].given") { value(contains(true, false, false, false, false)) }
            }
            audited(scene.lab).count { it == "consent.capture.recorded" } shouldBe 1
        }

        @Test
        fun `asking again replaces earlier consent, and a purpose left unticked ends`() {
            val scene = scene()
            capture(scene, choices(sendCode(scene).id(), messages.latestCode(scene.mobile), listOf("testing-and-reporting", "reminders")))
            capture(scene, choices(sendCode(scene).id(), messages.latestCode(scene.mobile), listOf("testing-and-reporting")))
                .andExpect { status { isCreated() } }

            mvc.get("$PATIENTS/${scene.patient}") { with(scene.desk) }.andExpect {
                jsonPath("$.purposes[*].status") { value(contains("given", "declined", "declined", "declined", "declined")) }
            }
            records(scene) shouldContainExactly
                listOf(
                    "testing-and-reporting" to "superseded",
                    "reminders" to "withdrawn",
                    "testing-and-reporting" to null,
                )
            scene.has("testing-and-reporting") shouldBe true
            scene.has("reminders") shouldBe false
            events
                .stream(ConsentWithdrawn::class.java)
                .filter { it.patientId == PatientId(scene.patient) }
                .map { it.purposes }
                .toList() shouldContainExactly listOf(listOf("reminders"))
        }

        @Test
        fun `a code goes only to a number on the record, and at most five an hour`() {
            val scene = scene()
            val stranger = scenes.nextPerson().mobile

            sendCode(scene, mobile = stranger).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_MOBILE_NOT_ON_RECORD") }
            }
            repeat(5) { sendCode(scene).andExpect { status { isCreated() } } }
            sendCode(scene, channel = "whatsapp").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_TOO_MANY_CODES") }
            }
            messages.sentTo(stranger).size shouldBe 0
        }

        @Test
        fun `choices must fit the latest notice version`() {
            val scene = scene()
            val check = sendCode(scene).id()
            val code = messages.latestCode(scene.mobile)

            capture(scene, choices(check, code, listOf("marketing", "reminders", "reminders"), language = "ta")).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("CONSENT_CAPTURE_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("language", "purposes[0]", "purposes[2]")) }
                jsonPath("$.errors[*].code") { value(contains("Unknown", "Unknown", "Duplicate")) }
            }
            scenes.publishNotice(scene.admin, ifMatch = 1)
            capture(scene, choices(check, code)).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_NOTICE_VERSION_SUPERSEDED") }
            }
            capture(scene, choices(check, code, noticeVersion = 2)).andExpect { status { isCreated() } }

            val unpublished = tenants.create()
            val desk = staff(unpublished, StandardRole.FRONT_DESK)
            val person = scenes.nextPerson()
            val patient = scenes.register(desk, person.mobile)
            mvc.post("$PATIENTS/$patient/mobile-checks") { sendJson(desk, codeRequest(person.mobile)) }.andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_NOTICE_NOT_PUBLISHED") }
            }
        }

        @Test
        fun `the desk captures, every member of staff sees, and no lab sees another's`() {
            val scene = scene()
            val technologist = staff(scene.lab, StandardRole.TECHNOLOGIST)
            mvc.post("$PATIENTS/${scene.patient}/mobile-checks") { sendJson(technologist, codeRequest(scene.mobile)) }.andExpect {
                status { isForbidden() }
            }
            capture(
                scene,
                choices(sendCode(scene, staff = staff(scene.lab, StandardRole.PHLEBOTOMIST)).id(), messages.latestCode(scene.mobile)),
            )
                .andExpect { status { isCreated() } }

            val otherDesk = staff(tenants.create(), StandardRole.FRONT_DESK)
            mvc.get("$PATIENTS/${scene.patient}") { with(otherDesk) }.andExpect { status { isNotFound() } }
            mvc.post("$PATIENTS/${scene.patient}/mobile-checks") { sendJson(otherDesk, codeRequest(scene.mobile)) }.andExpect {
                status { isNotFound() }
            }
            mvc.get("$PATIENTS/${UUID.randomUUID()}") { with(scene.desk) }.andExpect { status { isNotFound() } }
        }

        @Test
        fun `captures, codes and records are never rewritten, and a record ends once`() {
            val scene = scene()
            capture(scene, choices(sendCode(scene).id(), messages.latestCode(scene.mobile), listOf("reminders")))
            capture(scene, choices(sendCode(scene).id(), messages.latestCode(scene.mobile), emptyList()))

            listOf(
                "update consent.capture set language = 'en'",
                "update consent.mobile_check set mobile = '9999999999'",
                "update consent.consent_record set purpose = 'marketing'",
            ).forEach { sql ->
                shouldThrow<SQLException> { TestDatabase.appConnection().use { it.createStatement().use { s -> s.executeUpdate(sql) } } }
                    .sqlState shouldBe INSUFFICIENT_PRIVILEGE
            }
            shouldThrow<SQLException> {
                TestDatabase.executeAsOwner(
                    "update consent.consent_record set ended_at = now(), ended_reason = 'withdrawn' " +
                        "where tenant_id = '${scene.lab.tenantId}' and ended_at is not null",
                )
            }.sqlState shouldBe CHECK_VIOLATION
        }

        private fun scene(): ConsentScene = scenes.scene()

        private fun ConsentScene.has(purpose: String): Boolean = lab.asSystem { consents.has(PatientId(patient), purpose) }

        private fun staff(
            lab: TestTenant,
            role: StandardRole,
        ): RequestPostProcessor = scenes.staff(lab, role)

        private fun sendCode(
            scene: ConsentScene,
            mobile: String = scene.mobile,
            channel: String = "sms",
            language: String = "en",
            staff: RequestPostProcessor = scene.desk,
        ): ResultActionsDsl =
            mvc.post("$PATIENTS/${scene.patient}/mobile-checks") {
                sendJson(staff, codeRequest(mobile, channel, language))
            }

        private fun codeRequest(
            mobile: String,
            channel: String = "sms",
            language: String = "en",
        ) = mapOf("mobile" to mobile, "channel" to channel, "language" to language)

        private fun choices(
            check: UUID,
            code: String,
            purposes: List<String> = listOf("testing-and-reporting"),
            language: String = "en",
            noticeVersion: Int = 1,
        ) = mapOf(
            "noticeVersion" to noticeVersion,
            "language" to language,
            "purposes" to purposes,
            "mobileCheckId" to check,
            "code" to code,
        )

        private fun capture(
            scene: ConsentScene,
            choices: Map<String, Any>,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post("$PATIENTS/${scene.patient}/captures") {
                sendJson(scene.desk, choices, key)
            }

        private fun MockHttpServletRequestDsl.sendJson(
            staff: RequestPostProcessor,
            body: Any,
            key: UUID = UUID.randomUUID(),
        ) = scenes.sendJson(this, staff, body, key)

        private fun given(scene: ConsentScene): List<List<String>> =
            events
                .stream(ConsentGiven::class.java)
                .filter { it.patientId == PatientId(scene.patient) }
                .map { it.purposes }
                .toList()

        /** The patient's consent records, oldest first: each purpose, and why it ended, if it did. */
        private fun records(scene: ConsentScene): List<Pair<String, String?>> =
            checkNotNull(
                scene.lab.asSystem {
                    transactions.execute {
                        dsl
                            .select(CONSENT_RECORD.PURPOSE, CONSENT_RECORD.ENDED_REASON)
                            .from(CONSENT_RECORD)
                            .where(CONSENT_RECORD.PATIENT_ID.eq(scene.patient))
                            .orderBy(CONSENT_RECORD.GIVEN_AT, CONSENT_RECORD.ID)
                            .fetch { (purpose, reason) -> purpose to reason }
                    }
                },
            )

        private fun audited(lab: TestTenant): List<String> = scenes.audited(lab).map { it.first }

        private companion object {
            const val PATIENTS = ConsentScenes.PATIENTS
            const val INSUFFICIENT_PRIVILEGE = "42501"
            const val CHECK_VIOLATION = "23514"
        }
    }
