package com.labos.consent.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.Consents
import com.labos.consent.internal.db.jooq.Tables.CAPTURE
import com.labos.consent.internal.db.jooq.Tables.MOBILE_CHECK
import com.labos.consent.internal.web.ConsentScenes.Companion.PATIENTS
import com.labos.identity.PatientId
import com.labos.platform.PatientLinkToken
import com.labos.platform.TenantId
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestMessages
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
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
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** The pages a patient opens from an invitation, as their phone would: plain GETs and form posts, with no session. */
@IntegrationTest
@Verifies("REQ-CONS-004", "REQ-SEC-008")
internal class InvitationPageTest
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
        fun `the patient reads the notice, ticks purposes, confirms with a code, and records their choices themselves`() {
            val phone = qrInvitation()

            phone.open().andExpect {
                status { isOk() }
                content { contentTypeCompatibleWith(MediaType.TEXT_HTML) }
                content { string(containsString("Demo Diagnostics Private Limited")) }
                content { string(containsString("For T. P.")) }
                content { string(containsString("""<html lang="en">""")) }
                content { string(containsString("""name="purpose" value="testing-and-reporting"""")) }
                content { string(containsString("Number ending ${phone.scene.mobile.takeLast(4)} (yours)")) }
            }
            val page = phone.sendCode(listOf("testing-and-reporting", "reminders")).andExpect { status { isSeeOther() } }.location()
            page shouldMatch
                Regex(
                    """^/c/[A-Za-z0-9_-]{43}\?lang=en&purpose=testing-and-reporting&purpose=reminders""" +
                        """&mobile=0&via=sms&check=[0-9a-f-]{36}#confirm$""",
                )
            val check = UUID.fromString(page.substringAfter("check=").substringBefore('#'))
            phone.get(page.substringBefore('#')).andExpect {
                status { isOk() }
                content { string(containsString("""name="check" value="$check"""")) }
                content { string(containsString("""autocomplete="one-time-code"""")) }
                content { string(containsString("""value="reminders" checked""")) }
            }

            val code = messages.latestCode(phone.scene.mobile)
            phone.record(listOf("testing-and-reporting", "reminders"), check, code).andExpect {
                status { isSeeOther() }
                header { string("Location", "${phone.path}?lang=en") }
            }
            phone.open().andExpect {
                status { isOk() }
                content { string(containsString("Your choices are recorded")) }
                content { string(containsString("Testing and reporting")) }
                content { string(not(containsString("name=\"purpose\""))) }
            }

            capture(phone) shouldBe CaptureRow("qr", capturedBy = null, invitation = phone.invitation)
            checkSentBy(phone, check) shouldBe null
            phone.scene.lab.asSystem {
                consents.has(PatientId(phone.scene.patient), "reminders") shouldBe true
                consents.has(PatientId(phone.scene.patient), "report-by-sms") shouldBe false
            }
            mvc.get("$PATIENTS/${phone.scene.patient}/invitations/${phone.invitation}") { with(phone.scene.desk) }.andExpect {
                jsonPath("$.status") { value("answered") }
                jsonPath("$.captureId") { exists() }
            }
            messages.sentTo(phone.scene.mobile).first().template shouldBe "consent.receipt"
            scenes.audited(phone.scene.lab) shouldContainExactly
                listOf(
                    "consent.notice.published" to "user",
                    "consent.invitation.issued" to "user",
                    "consent.mobile-check.sent" to "patient",
                    "consent.capture.recorded" to "patient",
                )
        }

        @Test
        fun `a link sent by message opens in the browser's language, and records the capture as made on the web`() {
            val scene = scenes.scene()
            val invitation =
                mvc
                    .post("$PATIENTS/${scene.patient}/invitations") {
                        scenes.sendJson(
                            this,
                            scene.desk,
                            mapOf("channel" to "web", "mobile" to scene.mobile, "messageChannel" to "sms", "language" to "hi"),
                        )
                    }.andExpect { status { isCreated() } }
                    .id()
            val phone = Phone(scene, invitation, messages.latestInvitationLink(scene.mobile).removePrefix(BASE_URL))

            phone.open(language = "hi-IN,hi;q=0.9,en;q=0.8").andExpect {
                status { isOk() }
                content { string(containsString("""<html lang="hi">""")) }
                content { string(containsString("आपकी गोपनीयता संबंधी पसंद")) }
                content { string(containsString("""href="${phone.path}?lang=en" lang="en"""")) }
                content { string(containsString("""aria-current="true"""")) }
            }
            phone.get("${phone.path}?lang=en", language = "hi").andExpect {
                content { string(containsString("""<html lang="en">""")) }
            }
            phone.get("${phone.path}?lang=ta", language = "ta").andExpect {
                content { string(containsString("""<html lang="en">""")) }
            }

            val check = phone.sendCode(language = "hi").checkId()
            messages.sentTo(scene.mobile).first().language shouldBe "hi"
            phone.record(check = check, code = messages.latestCode(scene.mobile), language = "hi").andExpect {
                status { isSeeOther() }
                header { string("Location", "${phone.path}?lang=hi") }
            }
            phone.get("${phone.path}?lang=hi").andExpect {
                content { string(containsString("आपकी पसंद दर्ज हो गई है")) }
                content { string(not(containsString("Testing and reporting"))) }
            }
            // Read again in English, the purposes are in English too, not the language they were ticked in.
            phone.get("${phone.path}?lang=en").andExpect {
                content { string(containsString("Your choices are recorded")) }
                content { string(containsString("Testing and reporting")) }
            }
            capture(phone) shouldBe CaptureRow("web", capturedBy = null, invitation = invitation)
        }

        @Test
        fun `a wrong code shows on the page and counts, and once locked the page offers a new code`() {
            val phone = qrInvitation()
            val check = phone.sendCode().checkId()
            val code = messages.latestCode(phone.scene.mobile)
            val wrong = if (code == "000000") "000001" else "000000"

            phone.record(check = check, code = "12ab").andExpect {
                status { isBadRequest() }
                content { string(containsString("Enter the six digits from the message.")) }
                content { string(containsString("""href="#code"""")) }
            }
            phone.record(check = check, code = wrong).andExpect {
                status { isBadRequest() }
                content { string(containsString("That code is wrong.")) }
                content { string(containsString("""aria-invalid="true"""")) }
            }
            repeat(4) { phone.record(check = check, code = wrong) }
            phone.record(check = check, code = code).andExpect {
                status { isUnprocessableContent() }
                content { string(containsString("Too many wrong codes. Send a new code.")) }
                content { string(not(containsString("""name="check""""))) }
                content { string(containsString(">Send code<")) }
            }
            phone.record(check = phone.sendCode().checkId(), code = messages.latestCode(phone.scene.mobile)).andExpect {
                status { isSeeOther() }
            }
        }

        @Test
        fun `a code must be chosen for a number and a channel, and the page keeps the patient's ticks`() {
            val phone = qrInvitation()

            phone.post("${phone.path}/code") { param("purpose", "reminders") }.andExpect {
                status { isBadRequest() }
                content { string(containsString("Choose the number to send the code to.")) }
                content { string(containsString("Choose SMS or WhatsApp.")) }
                content { string(containsString("""value="reminders" checked""")) }
            }
            phone.record(check = UUID.randomUUID(), code = "123456").andExpect {
                status { isSeeOther() }
                header { string("Location", "${phone.path}?lang=en&purpose=testing-and-reporting&mobile=0&via=sms") }
            }
            phone.post(phone.path) { param("code", "123456") }.andExpect {
                status { isSeeOther() }
                header { string("Location", phone.path) }
            }
        }

        @Test
        fun `the lab updating its notice mid-way shows the new one, and the same code confirms choices on it`() {
            val phone = qrInvitation()
            val check = phone.sendCode().checkId()
            val code = messages.latestCode(phone.scene.mobile)
            scenes.publishNotice(phone.scene.admin, ifMatch = 1)

            phone.record(check = check, code = code).andExpect {
                status { isConflict() }
                content { string(containsString("The lab has just updated its notice.")) }
                content { string(containsString("""name="notice" value="2"""")) }
            }
            phone.record(check = check, code = code, notice = 2).andExpect { status { isSeeOther() } }
        }

        @Test
        fun `a link that is unknown, replaced, expired or another patient's opens no record`() {
            val phone = qrInvitation()
            val stranger = PatientLinkToken.issue(phone.scene.lab.tenantId).value
            val elsewhere = PatientLinkToken.issue(TenantId.new()).value

            listOf("/c/$stranger", "/c/$elsewhere", "/c/not-a-token").forEach { path ->
                phone.get(path).andExpect {
                    status { isNotFound() }
                    content { string(containsString("This link doesn&#39;t work")) }
                }
            }
            phone
                .post("/c/$stranger/code") {
                    param("mobile", "0")
                    param("via", "sms")
                }.andExpect { status { isNotFound() } }

            val replacing = qrInvitation(phone.scene)
            phone.open().andExpect { status { isNotFound() } }
            replacing.open().andExpect { status { isOk() } }
            TestDatabase.executeAsOwner(
                "update consent.invitation set issued_at = issued_at - interval '31 minutes', " +
                    "expires_at = expires_at - interval '31 minutes' where id = '${replacing.invitation}'",
            )
            replacing.open().andExpect { status { isNotFound() } }
            replacing.sendCode().andExpect { status { isNotFound() } }
        }

        @Test
        fun `patient pages keep no session, set no cookie, are never cached or framed, and leak no referrer`() {
            val phone = qrInvitation()

            listOf(phone.open(), phone.sendCode(), phone.get("/c/not-a-token")).forEach { response ->
                response.andExpect {
                    header { doesNotExist("Set-Cookie") }
                    header { string("Content-Security-Policy", containsString("default-src 'none'")) }
                    header { string("Content-Security-Policy", containsString("frame-ancestors 'none'")) }
                    header { string("Content-Security-Policy", containsString("form-action 'self'")) }
                    header { string("Referrer-Policy", "no-referrer") }
                    header { string("X-Frame-Options", "DENY") }
                    header { string("Cache-Control", containsString("no-store")) }
                }
                response.andReturn().request.getSession(false) shouldBe null
            }
            phone.get("/patient-pages/patient-pages.css").andExpect {
                status { isOk() }
                header { string("Cache-Control", containsString("max-age=3600")) }
            }
        }

        @Test
        fun `codes asked for through one link are limited, and the page says to wait`() {
            val phone = qrInvitation()

            repeat(5) { phone.sendCode().andExpect { status { isSeeOther() } } }
            phone.sendCode().andExpect {
                status { isTooManyRequests() }
                header { string("Retry-After", "300") }
                content { string(containsString("Too many tries")) }
            }
        }

        @Test
        fun `a patient sent five codes in the hour, at the desk or on the phone, is told to wait`() {
            val phone = qrInvitation()
            repeat(5) {
                mvc
                    .post("$PATIENTS/${phone.scene.patient}/mobile-checks") {
                        val request = mapOf("mobile" to phone.scene.mobile, "channel" to "sms", "language" to "en")
                        scenes.sendJson(this, phone.scene.desk, request)
                    }.andExpect { status { isCreated() } }
            }

            phone.sendCode().andExpect {
                status { isUnprocessableContent() }
                content { string(containsString("Too many codes were sent.")) }
            }
        }

        /** The phone a patient opened [path] on: its own address, so each test's rate limits are its own. */
        private inner class Phone(
            val scene: ConsentScene,
            val invitation: UUID,
            val path: String,
        ) {
            val token: String = path.substringAfterLast('/')
            private val ip = "198.51.100.${ADDRESSES.incrementAndGet() % ADDRESS_RANGE + 1}"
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

            fun post(
                path: String,
                form: MockHttpServletRequestDsl.() -> Unit,
            ): ResultActionsDsl =
                mvc
                    .post(path) {
                        with(fromPhone)
                        contentType = MediaType.APPLICATION_FORM_URLENCODED
                        form()
                    }.andExpect { content { string(not(containsString(MISSING_MESSAGE))) } }

            fun sendCode(
                purposes: List<String> = listOf("testing-and-reporting"),
                language: String = "en",
            ): ResultActionsDsl =
                post("$path/code") {
                    param("lang", language)
                    param("notice", "1")
                    purposes.forEach { param("purpose", it) }
                    param("mobile", "0")
                    param("via", "sms")
                }

            fun record(
                purposes: List<String> = listOf("testing-and-reporting"),
                check: UUID,
                code: String,
                notice: Int = 1,
                language: String = "en",
            ): ResultActionsDsl =
                post(path) {
                    param("lang", language)
                    param("notice", notice.toString())
                    purposes.forEach { param("purpose", it) }
                    param("mobile", "0")
                    param("via", "sms")
                    param("check", check.toString())
                    param("code", code)
                }
        }

        /** Invites [scene]'s patient by a QR code, and opens the link as their phone would. */
        private fun qrInvitation(scene: ConsentScene = scenes.scene()): Phone {
            val issued =
                mvc
                    .post("$PATIENTS/${scene.patient}/invitations") { scenes.sendJson(this, scene.desk, mapOf("channel" to "qr")) }
                    .andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString
            val link = JsonPath.read<String>(issued, "$.link")
            return Phone(scene, UUID.fromString(JsonPath.read(issued, "$.id")), link.removePrefix(BASE_URL))
        }

        private fun ResultActionsDsl.location(): String = checkNotNull(andReturn().response.getHeader("Location"))

        private fun ResultActionsDsl.checkId(): UUID = UUID.fromString(location().substringAfter("check=").substringBefore('#'))

        private data class CaptureRow(
            val channel: String,
            val capturedBy: UUID?,
            val invitation: UUID?,
        )

        private fun capture(phone: Phone): CaptureRow =
            checkNotNull(
                phone.scene.lab.asSystem {
                    transactions.execute {
                        dsl
                            .select(CAPTURE.CHANNEL, CAPTURE.CAPTURED_BY, CAPTURE.INVITATION_ID)
                            .from(CAPTURE)
                            .where(CAPTURE.PATIENT_ID.eq(phone.scene.patient))
                            .fetchOne { (channel, by, invitation) -> CaptureRow(channel, by, invitation) }
                    }
                },
            )

        private fun checkSentBy(
            phone: Phone,
            check: UUID,
        ): UUID? =
            phone.scene.lab.asSystem {
                transactions.execute {
                    dsl.select(MOBILE_CHECK.SENT_BY).from(MOBILE_CHECK).where(MOBILE_CHECK.ID.eq(check)).fetchOne(MOBILE_CHECK.SENT_BY)
                }
            }

        private companion object {
            const val BASE_URL = "https://patient.example.invalid"
            const val ADDRESS_RANGE = 250

            /** How Thymeleaf shows a message key with no message, such as `??consent.invitation.x_en??`. */
            const val MISSING_MESSAGE = "??"
            val ADDRESSES = AtomicInteger()
        }
    }
