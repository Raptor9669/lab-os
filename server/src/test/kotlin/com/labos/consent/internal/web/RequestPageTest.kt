package com.labos.consent.internal.web

import com.labos.consent.internal.db.jooq.Tables.RIGHTS_REQUEST
import com.labos.consent.internal.web.ConsentScenes.Companion.PATIENTS
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestMessages
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Making a rights request on the privacy page, as the patient's phone would: plain GETs and form posts, with no session. */
@IntegrationTest
@Verifies("REQ-CONS-006")
internal class RequestPageTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val scenes: ConsentScenes,
        private val messages: TestMessages,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        fun `the page lists the patient's rights with their periods, and the request page asks for a type first`() {
            val phone = consentedPhone()

            phone.get(phone.path).andExpect {
                content { string(containsString("Your rights")) }
                content { string(containsString("Erase your data")) }
                content { string(containsString("The lab answers within 30 days.")) }
                content { string(containsString("""href="${phone.path}/requests?lang=en"""")) }
                content { string(not(containsString("Your requests"))) }
            }
            phone.get("${phone.path}/requests?lang=en&step=type").andExpect {
                status { isBadRequest() }
                content { string(containsString("""href="#type-access"""")) }
                content { string(containsString("Choose what you want to ask the lab.")) }
            }
            phone.get("${phone.path}/requests?lang=en&type=erasure").andExpect {
                status { isOk() }
                content { string(containsString("""<textarea id="details" name="details"""")) }
                content { string(not(containsString("nomineeName"))) }
            }
        }

        @Test
        fun `the patient asks for erasure on their page, and a code sent to their number confirms it`() {
            val phone = consentedPhone()

            phone.sendCode("erasure", details = "").andExpect {
                status { isBadRequest() }
                content { string(containsString("Write what you want the lab to do.")) }
            }
            messages.sentTo(phone.scene.mobile).first().template shouldBe "consent.receipt"
            val sent =
                phone
                    .sendCode("erasure", details = DETAILS)
                    .andExpect {
                        status { isOk() }
                        content { string(containsString("A code was sent to the number ending")) }
                        content { string(containsString(DETAILS)) }
                        content { string(containsString("autofocus")) }
                    }.andReturn()
            val check = checkIn(sent)
            val code = messages.latestCode(phone.scene.mobile)

            phone.submit("erasure", check, wrong(code)).andExpect {
                status { isBadRequest() }
                content { string(containsString("That code is wrong.")) }
                content { string(containsString(DETAILS)) }
            }
            phone.submit("erasure", check, code).andExpect {
                status { isSeeOther() }
                header { string("Location", "${phone.path}?lang=en&done=requested#requests") }
            }
            phone.get("${phone.path}?lang=en&done=requested").andExpect {
                content { string(containsString("Your request is sent.")) }
                content { string(containsString("Your requests")) }
                content { string(containsString("The lab is working on it.")) }
            }
            made(phone) shouldContainExactly listOf(Made("erasure", "web", link = true, staff = false, method = "code"))
            messages.sentTo(phone.scene.mobile).first().let {
                it.template shouldBe "consent.rights-request"
                it.parameters.getValue("link") shouldStartWith BASE_URL
            }
            scenes.audited(phone.scene.lab).takeLast(1) shouldContainExactly listOf("consent.rights-request.opened" to "patient")
        }

        @Test
        fun `the lab's answer shows on the patient's page, with each kind of record kept and why`() {
            val phone = consentedPhone()
            phone.request("erasure")

            close(phone, mapOf("outcome" to "partly-completed", "response" to "Your other data is erased.", "kept" to listOf("reports")))
            val answer = messages.latestLink(phone.scene.mobile, "consent.rights-answer").removePrefix(BASE_URL)
            phone.get(answer).andExpect {
                content { string(containsString("Done in part, on")) }
                content { string(containsString("Your other data is erased.")) }
                content { string(containsString("Signed reports and result data: kept for 10 years. Basis: NABL 112A")) }
            }
        }

        @Test
        fun `a nomination asks for the nominee, in the patient's language, and names them once the lab completes it`() {
            val phone = consentedPhone(language = "hi")

            phone.get("${phone.path}/requests?lang=hi&type=nomination").andExpect {
                content { string(containsString("""<html lang="hi">""")) }
                content { string(containsString("उनका पूरा नाम")) }
                content { string(containsString("""<option value="spouse">पति या पत्नी</option>""")) }
            }
            phone.sendCode("nomination", details = DETAILS, language = "hi").andExpect {
                status { isBadRequest() }
                content { string(containsString("""href="#nominee-name"""")) }
                content { string(containsString("""href="#nominee-relationship"""")) }
                content { string(containsString("""href="#nominee-mobile"""")) }
            }
            val nominee =
                mapOf(
                    "nomineeName" to "Test Nominee",
                    "nomineeRelationship" to "spouse",
                    "nomineeMobile" to scenes.nextPerson().mobile,
                )
            val check = checkIn(phone.sendCode("nomination", DETAILS, language = "hi", extra = nominee).andReturn())
            phone
                .submit("nomination", check, messages.latestCode(phone.scene.mobile), language = "hi", extra = nominee)
                .andExpect { status { isSeeOther() } }

            close(phone, mapOf("outcome" to "completed", "response" to "Recorded."))
            phone.get("${phone.path}?lang=hi").andExpect {
                content { string(containsString("आपके नॉमिनी Test Nominee (पति या पत्नी) हैं।")) }
                content { string(containsString("पूरा हुआ।")) }
            }
        }

        @Test
        fun `a code that can no longer confirm the request is dropped, with what the patient wrote kept`() {
            val phone = consentedPhone()
            val check = checkIn(phone.sendCode("grievance", DETAILS).andReturn())
            TestDatabase.executeAsOwner(
                "update consent.mobile_check set sent_at = sent_at - interval '1 hour', expires_at = expires_at - interval '1 hour' " +
                    "where id = '$check'",
            )

            phone.submit("grievance", check, messages.latestCode(phone.scene.mobile)).andExpect {
                status { isUnprocessableContent() }
                content { string(containsString("The code has expired. Send a new code.")) }
                content { string(containsString(DETAILS)) }
                content { string(not(containsString("""name="check""""))) }
            }
            val (desk, deskCode) = scenes.deskCode(phone.scene)
            phone.submit("grievance", desk, deskCode).andExpect {
                status { isUnprocessableContent() }
                content { string(containsString("That code can no longer be used.")) }
            }
            // Nor does a code asked for on the page confirm anything at the desk.
            val page = checkIn(phone.sendCode("grievance", DETAILS).andReturn())
            mvc
                .post("$PATIENTS/${phone.scene.patient}/rights-requests") {
                    scenes.sendJson(
                        this,
                        phone.scene.desk,
                        mapOf(
                            "type" to "access",
                            "channel" to "desk",
                            "language" to "en",
                            "details" to DETAILS,
                            "identity" to
                                mapOf("method" to "code", "mobileCheckId" to page, "code" to messages.latestCode(phone.scene.mobile)),
                        ),
                    )
                }.andExpect { status { isNotFound() } }
            made(phone) shouldBe emptyList()
            phone.get("/p/${UUID.randomUUID()}/requests").andExpect { status { isNotFound() } }
        }

        /** Has a patient consent at the desk, and opens the link in their receipt as their phone would. */
        private fun consentedPhone(language: String = "en"): Phone {
            val scene = scenes.scene()
            scenes.consent(scene, listOf("testing-and-reporting"), language)
            return Phone(scene, messages.latestLink(scene.mobile, "consent.receipt").removePrefix(BASE_URL))
        }

        private inner class Phone(
            val scene: ConsentScene,
            val path: String,
        ) {
            private val ip = "198.51.100.${ADDRESSES.incrementAndGet() % ADDRESS_RANGE + 1}"
            private val fromPhone = RequestPostProcessor { request -> request.apply { remoteAddr = ip } }

            fun get(path: String): ResultActionsDsl =
                mvc.get(path) { with(fromPhone) }.andExpect { content { string(not(containsString(MISSING_MESSAGE))) } }

            fun sendCode(
                type: String,
                details: String,
                language: String = "en",
                extra: Map<String, String> = emptyMap(),
            ): ResultActionsDsl =
                post(
                    "$path/requests/code",
                    type,
                    language,
                    extra + mapOf("details" to details, "mobile" to "0", "via" to "sms"),
                )

            fun submit(
                type: String,
                check: UUID,
                code: String,
                language: String = "en",
                extra: Map<String, String> = emptyMap(),
            ): ResultActionsDsl =
                post(
                    "$path/requests",
                    type,
                    language,
                    extra + mapOf("details" to DETAILS, "mobile" to "0", "via" to "sms", "check" to check.toString(), "code" to code),
                )

            /** Makes a request of [type] on the page, confirmed by the code sent for it. */
            fun request(type: String) {
                val check = checkIn(sendCode(type, DETAILS).andReturn())
                submit(type, check, messages.latestCode(scene.mobile)).andExpect { status { isSeeOther() } }
            }

            private fun post(
                path: String,
                type: String,
                language: String,
                fields: Map<String, String>,
            ): ResultActionsDsl =
                mvc
                    .post(path) {
                        with(fromPhone)
                        contentType = MediaType.APPLICATION_FORM_URLENCODED
                        param("lang", language)
                        param("type", type)
                        fields.forEach { (name, value) -> param(name, value) }
                    }.andExpect { content { string(not(containsString(MISSING_MESSAGE))) } }
        }

        /** Has the lab admin close [phone]'s patient's only request with [closing]. */
        private fun close(
            phone: Phone,
            closing: Map<String, Any>,
        ) {
            mvc
                .post("/api/v1/consent/rights-requests/${requestOf(phone)}/closure") { scenes.sendJson(this, phone.scene.admin, closing) }
                .andExpect { status { isOk() } }
        }

        /** The code's check the page carries in its form. */
        private fun checkIn(result: MvcResult): UUID =
            UUID.fromString(checkNotNull(CHECK.find(result.response.contentAsString)) { "The page carries no code" }.groupValues[1])

        private fun wrong(code: String): String = if (code == "111111") "222222" else "111111"

        private data class Made(
            val type: String,
            val channel: String,
            val link: Boolean,
            val staff: Boolean,
            val method: String?,
        )

        /** [phone]'s patient's requests, oldest first. */
        private fun made(phone: Phone): List<Made> =
            checkNotNull(
                phone.scene.lab.asSystem {
                    transactions.execute {
                        dsl
                            .selectFrom(RIGHTS_REQUEST)
                            .where(RIGHTS_REQUEST.PATIENT_ID.eq(phone.scene.patient))
                            .orderBy(RIGHTS_REQUEST.RECEIVED_AT)
                            .fetch { Made(it.type, it.channel, it.privacyLinkId != null, it.receivedBy != null, it.identityMethod) }
                    }
                },
            )

        private fun requestOf(phone: Phone): UUID =
            checkNotNull(
                phone.scene.lab.asSystem {
                    transactions.execute {
                        dsl.select(
                            RIGHTS_REQUEST.ID,
                        ).from(RIGHTS_REQUEST).where(RIGHTS_REQUEST.PATIENT_ID.eq(phone.scene.patient)).fetchSingle().value1()
                    }
                },
            )

        private companion object {
            const val BASE_URL = "https://patient.example.invalid"
            const val DETAILS = "Please erase what you hold about me."
            const val ADDRESS_RANGE = 250

            /** How Thymeleaf shows a message key with no message. */
            const val MISSING_MESSAGE = "??"
            val ADDRESSES = AtomicInteger()
            val CHECK = Regex("""name="check" value="([0-9a-f-]{36})"""")
        }
    }
