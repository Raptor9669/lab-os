package com.labos.consent.internal.web

import com.labos.consent.Consents
import com.labos.consent.internal.db.jooq.Tables.WITHDRAWAL
import com.labos.consent.internal.web.ConsentScenes.Companion.PATIENTS
import com.labos.identity.PatientId
import com.labos.platform.PatientLinkToken
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestMessages
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.atomic.AtomicInteger

/** The privacy page a patient opens from the link in a message, as their phone would: plain GETs and form posts, with no session. */
@IntegrationTest
@Verifies("REQ-CONS-005", "REQ-SEC-008")
internal class PrivacyPageTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val scenes: ConsentScenes,
        private val messages: TestMessages,
        private val consents: Consents,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        fun `the link in the receipt opens the patient's page, where one button withdraws what they tick`() {
            val phone = consentedPhone(listOf("testing-and-reporting", "reminders"))

            phone.open().andExpect {
                status { isOk() }
                content { contentTypeCompatibleWith(MediaType.TEXT_HTML) }
                content { string(containsString("Demo Diagnostics Private Limited")) }
                content { string(containsString("For T. P.")) }
                content { string(containsString("Testing and reporting")) }
                content { string(containsString("""name="purpose" value="reminders"""")) }
                content { string(containsString("call the lab on +91 20 5550 0100 or write to privacy@demo.example")) }
                header { doesNotExist("Set-Cookie") }
                header { string("Referrer-Policy", "no-referrer") }
                header { string("Cache-Control", containsString("no-store")) }
            }
            phone.withdraw(listOf("reminders")).andExpect {
                status { isSeeOther() }
                header { string("Location", "${phone.path}?lang=en&done=withdrawn") }
            }
            phone.get("${phone.path}?lang=en&done=withdrawn").andExpect {
                status { isOk() }
                content { string(containsString("Your consent is withdrawn.")) }
                content { string(containsString("You withdrew your consent on")) }
                content { string(not(containsString("""value="reminders""""))) }
                content { string(containsString("""value="testing-and-reporting"""")) }
            }

            phone.scene.lab.asSystem {
                consents.has(PatientId(phone.scene.patient), "reminders") shouldBe false
                consents.has(PatientId(phone.scene.patient), "testing-and-reporting") shouldBe true
            }
            withdrawals(phone) shouldContainExactly listOf("web" to true)
            mvc.get("$PATIENTS/${phone.scene.patient}") { with(phone.scene.desk) }.andExpect {
                jsonPath("$.purposes[2].status") { value("withdrawn") }
            }
            messages.sentTo(phone.scene.mobile).first().template shouldBe "consent.withdrawal"
            scenes.audited(phone.scene.lab).takeLast(1) shouldContainExactly listOf("consent.withdrawal.recorded" to "patient")
        }

        @Test
        fun `the page comes in the patient's language, and says when there is nothing to withdraw`() {
            val phone = consentedPhone(listOf("reminders"), language = "hi")

            phone.open(language = "hi-IN,hi;q=0.9").andExpect {
                content { string(containsString("""<html lang="hi">""")) }
                content { string(containsString("आपकी सहमतियाँ")) }
                content { string(containsString("""href="${phone.path}?lang=en" lang="en"""")) }
            }
            phone.withdraw(listOf("reminders"), language = "hi").andExpect {
                header { string("Location", "${phone.path}?lang=hi&done=withdrawn") }
            }
            phone.get("${phone.path}?lang=hi&done=withdrawn").andExpect {
                content { string(containsString("आपकी सहमति वापस ले ली गई है।")) }
                content { string(containsString("वापस लेने के लिए कुछ नहीं है")) }
                content { string(not(containsString("""type="submit""""))) }
            }
        }

        @Test
        fun `nothing ticked, or consents changed meanwhile, withdraws nothing and says why`() {
            val phone = consentedPhone(listOf("testing-and-reporting", "reminders"))

            phone.withdraw(emptyList()).andExpect {
                status { isBadRequest() }
                content { string(containsString("""href="#withdraw-testing-and-reporting"""")) }
                content { string(containsString("Tick each consent you want to withdraw.")) }
            }
            phone.withdraw(listOf("reminders")).andExpect { status { isSeeOther() } }
            phone.withdraw(listOf("reminders", "testing-and-reporting")).andExpect {
                status { isConflict() }
                content { string(containsString("Your consents changed meanwhile")) }
                content { string(not(containsString("""value="testing-and-reporting" checked"""))) }
            }
            withdrawals(phone) shouldContainExactly listOf("web" to true)
        }

        @Test
        fun `a link that is unknown, expired or of another kind opens nothing`() {
            val phone = consentedPhone(listOf("reminders"))
            val stranger = PatientLinkToken.issue(phone.scene.lab.tenantId).value

            listOf("/p/$stranger", "/p/not-a-token", "/c/${phone.token}").forEach { path ->
                phone.get(path).andExpect { status { isNotFound() } }
            }
            mvc
                .post("/p/$stranger/withdrawals") {
                    contentType = MediaType.APPLICATION_FORM_URLENCODED
                    param("purpose", "reminders")
                }.andExpect { status { isNotFound() } }

            TestDatabase.executeAsOwner(
                "update consent.privacy_link set issued_at = issued_at - interval '366 days', " +
                    "expires_at = expires_at - interval '366 days' where patient_id = '${phone.scene.patient}'",
            )
            phone.open().andExpect { status { isNotFound() } }
            phone.withdraw(listOf("reminders")).andExpect { status { isNotFound() } }
            phone.scene.lab.asSystem { consents.has(PatientId(phone.scene.patient), "reminders") shouldBe true }
        }

        /** Has a patient consent at the desk to [purposes], and opens the link in their receipt as their phone would. */
        private fun consentedPhone(
            purposes: List<String>,
            language: String = "en",
        ): Phone {
            val scene = scenes.scene()
            scenes.consent(scene, purposes, language)
            return Phone(scene, messages.latestLink(scene.mobile, "consent.receipt").removePrefix(BASE_URL))
        }

        private inner class Phone(
            val scene: ConsentScene,
            val path: String,
        ) {
            val token: String = path.substringAfterLast('/')
            private val ip = "203.0.113.${ADDRESSES.incrementAndGet() % ADDRESS_RANGE + 1}"
            private val fromPhone = RequestPostProcessor { request -> request.apply { remoteAddr = ip } }

            fun get(
                path: String,
                language: String? = null,
            ): ResultActionsDsl =
                mvc
                    .get(path) {
                        with(fromPhone)
                        language?.let { header("Accept-Language", it) }
                    }.andExpect { content { string(not(containsString(MISSING_MESSAGE))) } }

            fun open(language: String? = null): ResultActionsDsl = get(path, language)

            fun withdraw(
                purposes: List<String>,
                language: String = "en",
            ): ResultActionsDsl =
                mvc
                    .post("$path/withdrawals") {
                        with(fromPhone)
                        contentType = MediaType.APPLICATION_FORM_URLENCODED
                        param("lang", language)
                        purposes.forEach { param("purpose", it) }
                    }.andExpect { content { string(not(containsString(MISSING_MESSAGE))) } }
        }

        /** [phone]'s patient's withdrawals, oldest first: each one's channel, and whether it names the link used. */
        private fun withdrawals(phone: Phone): List<Pair<String, Boolean>> =
            checkNotNull(
                phone.scene.lab.asSystem {
                    transactions.execute {
                        dsl
                            .select(WITHDRAWAL.CHANNEL, WITHDRAWAL.PRIVACY_LINK_ID, WITHDRAWAL.WITHDRAWN_BY)
                            .from(WITHDRAWAL)
                            .where(WITHDRAWAL.PATIENT_ID.eq(phone.scene.patient))
                            .orderBy(WITHDRAWAL.WITHDRAWN_AT)
                            .fetch { (channel, link, by) -> (channel to (link != null)).also { by shouldBe null } }
                    }
                },
            )

        private companion object {
            const val BASE_URL = "https://patient.example.invalid"
            const val ADDRESS_RANGE = 250

            /** How Thymeleaf shows a message key with no message. */
            const val MISSING_MESSAGE = "??"
            val ADDRESSES = AtomicInteger()
        }
    }
