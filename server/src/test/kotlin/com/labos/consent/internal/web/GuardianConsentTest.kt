package com.labos.consent.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.internal.web.ConsentScenes.Companion.PATIENTS
import com.labos.platform.IST
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestMessages
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.util.UUID

/** A child's consent is their parent's or guardian's, at the desk and on the guardian's own phone (ADR-132). */
@IntegrationTest
@Verifies("REQ-CONS-013")
internal class GuardianConsentTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val scenes: ConsentScenes,
        private val messages: TestMessages,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        fun `a parent chooses for a child at the desk, by name, with a code to their own number`() {
            val scene = child("self", "parent")
            val (own, parents) = scene.numbers

            val ownCheck = sendCode(scene, own)
            capture(scene, ownCheck, own, "Test Parent").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_GUARDIAN_NUMBER_NEEDED") }
            }
            val check = sendCode(scene, parents)
            capture(scene, check, parents, guardian = null).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("guardianName") }
                jsonPath("$.errors[0].code") { value("Required") }
            }
            capture(scene, check, parents, "Test Parent").andExpect {
                status { isCreated() }
                jsonPath("$.guardian.name") { value("Test Parent") }
                jsonPath("$.guardian.relationship") { value("parent") }
            }

            mvc.get("$PATIENTS/${scene.patient}") { with(scene.desk) }.andExpect {
                jsonPath("$.child") { value(true) }
                jsonPath("$.lastCapture.guardian.name") { value("Test Parent") }
            }
            val audited = auditDetail(scene)
            audited shouldContain """"guardian": "parent""""
            audited shouldNotContain "Test Parent"
        }

        @Test
        fun `an adult chooses for themselves, and only their guardian's number names a guardian`() {
            val adult = scenes.scene()
            val check = sendCode(adult, adult.mobile)
            capture(adult, check, adult.mobile, "Test Guardian").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].code") { value("NotAllowed") }
            }
            capture(adult, check, adult.mobile, guardian = null).andExpect {
                status { isCreated() }
                jsonPath("$.guardian") { doesNotExist() }
            }
            mvc.get("$PATIENTS/${adult.patient}") { with(adult.desk) }.andExpect { jsonPath("$.child") { value(false) } }
        }

        @Test
        fun `a child's invitation needs a guardian's number, and goes to no other`() {
            val alone = child("self")
            invite(alone, mapOf("channel" to "qr")).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_GUARDIAN_NUMBER_NEEDED") }
            }
            val scene = child("self", "guardian")
            val (own, guardians) = scene.numbers
            val link = mapOf("channel" to "web", "messageChannel" to "sms", "language" to "en")
            invite(scene, link + ("mobile" to own)).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_GUARDIAN_NUMBER_NEEDED") }
            }
            invite(scene, link + ("mobile" to guardians)).andExpect { status { isCreated() } }
        }

        @Test
        fun `a guardian answers a child's invitation on their own phone`() {
            val scene = child("self", "guardian")
            val (own, guardians) = scene.numbers
            val issued = invite(scene, mapOf("channel" to "qr")).andReturn().response.contentAsString
            val page = JsonPath.read<String>(issued, "$.link").removePrefix("https://patient.example.invalid")

            // Only the guardian's number is offered, at its place on the record.
            mvc.get(page).andExpect {
                content { string(containsString("This patient may be under 18")) }
                content { string(containsString("Number ending ${guardians.takeLast(4)} (a guardian")) }
                content { string(not(containsString("Number ending ${own.takeLast(4)}"))) }
            }
            answer("$page/code", mobile = 0).andExpect {
                status { isUnprocessableContent() }
                content { string(containsString("must go to a parent")) }
                content { string(containsString("href=\"#mobile-1\"")) }
            }
            val confirm = checkNotNull(answer("$page/code", mobile = 1).andReturn().response.getHeader("Location"))
            mvc.get(confirm.substringBefore('#')).andExpect { content { string(containsString("name=\"guardian\"")) } }
            val code = messages.latestCode(guardians)
            val check = confirm.substringAfter("check=").substringBefore('#')
            answer(page, mobile = 1, check, code, guardian = " ").andExpect {
                status { isBadRequest() }
                content { string(containsString("Write your full name.")) }
            }
            answer(page, mobile = 1, check, code, guardian = "Test Guardian").andExpect { status { isSeeOther() } }

            mvc.get("$PATIENTS/${scene.patient}") { with(scene.desk) }.andExpect {
                jsonPath("$.lastCapture.channel") { value("qr") }
                jsonPath("$.lastCapture.guardian.name") { value("Test Guardian") }
                jsonPath("$.lastCapture.guardian.relationship") { value("guardian") }
            }
        }

        @Test
        fun `a name is kept as it was given`() {
            TestDatabase.appConnection().use { connection ->
                connection.metaData.getColumns(null, "consent", "capture", "guardian_name").use { it.next() shouldBe true }
                connection
                    .prepareStatement("select has_column_privilege('consent.capture', 'guardian_name', 'update')")
                    .executeQuery()
                    .use { row ->
                        row.next()
                        row.getBoolean(1) shouldBe false
                    }
            }
        }

        private class ChildScene(
            val scene: ConsentScene,
            val numbers: List<String>,
        )

        private val ChildScene.patient: UUID get() = scene.patient
        private val ChildScene.desk get() = scene.desk

        /** A lab with a ten-year-old on record, with a number for each of [relationships]. */
        private fun child(vararg relationships: String): ChildScene {
            val lab = scenes.scene()
            val numbers = relationships.map { scenes.nextPerson().mobile }
            val patient = scenes.register(lab.desk, LocalDate.now(IST).year - AGE, numbers.zip(relationships.toList()))
            return ChildScene(lab.copy(patient = patient, mobile = numbers.first()), numbers)
        }

        private fun sendCode(
            scene: ChildScene,
            mobile: String,
        ): UUID = sendCode(scene.scene, mobile)

        private fun sendCode(
            scene: ConsentScene,
            mobile: String,
        ): UUID =
            mvc
                .post("$PATIENTS/${scene.patient}/mobile-checks") {
                    scenes.sendJson(this, scene.desk, mapOf("mobile" to mobile, "channel" to "sms", "language" to "en"))
                }.andExpect { status { isCreated() } }
                .id()

        private fun capture(
            scene: ChildScene,
            check: UUID,
            mobile: String,
            guardian: String?,
        ): ResultActionsDsl = capture(scene.scene, check, mobile, guardian)

        private fun capture(
            scene: ConsentScene,
            check: UUID,
            mobile: String,
            guardian: String?,
        ): ResultActionsDsl {
            val choices =
                mapOf(
                    "noticeVersion" to 1,
                    "language" to "en",
                    "purposes" to listOf("testing-and-reporting"),
                    "mobileCheckId" to check,
                    "code" to messages.latestCode(mobile),
                )
            return mvc.post("$PATIENTS/${scene.patient}/captures") {
                scenes.sendJson(this, scene.desk, choices + listOfNotNull(guardian?.let { "guardianName" to it }))
            }
        }

        private fun invite(
            scene: ChildScene,
            request: Map<String, String>,
        ): ResultActionsDsl = mvc.post("$PATIENTS/${scene.patient}/invitations") { scenes.sendJson(this, scene.desk, request) }

        /** Sends the page's form to [path], as the guardian's phone would. */
        private fun answer(
            path: String,
            mobile: Int,
            check: String? = null,
            code: String? = null,
            guardian: String? = null,
        ): ResultActionsDsl {
            val form: MockHttpServletRequestDsl.() -> Unit = {
                contentType = MediaType.APPLICATION_FORM_URLENCODED
                param("lang", "en")
                param("notice", "1")
                param("purpose", "testing-and-reporting")
                param("mobile", mobile.toString())
                param("via", "sms")
                check?.let { param("check", it) }
                code?.let { param("code", it) }
                guardian?.let { param("guardian", it) }
            }
            return mvc.post(path) { form() }
        }

        private fun auditDetail(scene: ChildScene): String =
            checkNotNull(
                scene.scene.lab.asSystem {
                    transactions.execute {
                        dsl
                            .select(AUDIT_EVENT.DETAIL)
                            .from(AUDIT_EVENT)
                            .where(AUDIT_EVENT.ACTION.eq("consent.capture.recorded"))
                            .fetchSingle(AUDIT_EVENT.DETAIL)
                            ?.data()
                    }
                },
            )

        private companion object {
            const val AGE = 10
        }
    }
