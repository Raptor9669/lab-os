package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.internal.web.ConsentScene
import com.labos.consent.internal.web.ConsentScenes
import com.labos.integration.MessageChannel
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.ReadyReport
import com.labos.test.ResultsLab
import com.labos.test.TestCatalog
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.TestMessages
import com.labos.test.TestReports
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Delivering signed reports to patients (REQ-REPT-012, REQ-REPT-013, ADR-050): a link of its own by
 * WhatsApp or SMS, only with the patient's consent, opening a page behind their date of birth or a
 * code; and the page as the patient's phone opens it, with plain GETs and form posts and no session.
 * Invented patients and values, placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class ReportDeliveryTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val scenes: ConsentScenes,
        private val labs: TestLabs,
        private val messages: TestMessages,
    ) {
        @Test
        @Verifies("REQ-REPT-012", "REQ-REPT-013", "REQ-INTG-002")
        fun `a signed report goes to a patient who agreed by WhatsApp on its own, and they open it with a code`() {
            val (scene, lab) = patient(birth = mapOf("birthYear" to BIRTH_YEAR), purposes = listOf(WHATSAPP_PURPOSE), language = "hi")
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)

            val message = awaitMessage(scene.mobile, READY)
            message.channel shouldBe MessageChannel.WHATSAPP
            message.language shouldBe "hi"
            message.text shouldContain "से आपकी रिपोर्ट तैयार है"
            val link = message.parameters.getValue("link")
            link shouldStartWith "$PATIENT_PAGES/d/"
            expectSentOnItsOwnByWhatsApp(scene, report)

            val phone = Phone(link.removePrefix(PATIENT_PAGES))
            phone.get().andExpect {
                status { isOk() }
                content { string(containsString("""<html lang="hi">""")) }
                content { string(containsString("कोड भेजें")) }
            }
            val opening = openWithCode(phone, scene.mobile)

            phone.post("/report.pdf") { param("opening", opening) }.andExpect {
                status { isOk() }
                content { contentType(MediaType.APPLICATION_PDF) }
                header { string("Content-Disposition", containsString("attachment")) }
            }.andReturn().response.contentAsByteArray.decodeToString(endIndex = 5) shouldBe "%PDF-"
            phone.post("/report") {
                param("opening", opening)
                param("lang", "hi")
            }.andExpect {
                status { isOk() }
                content { string(containsString("आपकी रिपोर्ट तैयार है")) }
            }
            phone.post("/report.pdf") {
                param("opening", "A".repeat(OPENING_LENGTH))
                param("lang", "en")
            }.andExpect {
                status { isUnprocessableContent() }
                content { string(containsString("The report closed after a few minutes")) }
            }
            awaitDeliveries(scene.desk, report) { JsonPath.read<String?>(it, "$.items[0].openedAt") != null }

            labs.audited(lab.tenant, "reporting") shouldContainAll
                listOf(
                    "reporting.delivery.queued",
                    "reporting.report-link.code-sent",
                    "reporting.report-link.check-failed",
                    "reporting.report-link.opened",
                    "reporting.report-link.downloaded",
                )
        }

        /** The desk sees [report]'s automatic delivery by WhatsApp to [scene]'s patient, sent. */
        private fun expectSentOnItsOwnByWhatsApp(
            scene: ConsentScene,
            report: ReadyReport,
        ) {
            val body = awaitDeliveries(scene.desk, report) { JsonPath.read<String>(it, "$.items[0].status") == "sent" }
            JsonPath.read<Boolean>(body, "$.items[0].automatic") shouldBe true
            JsonPath.read<String>(body, "$.items[0].channel") shouldBe "whatsapp"
            JsonPath.read<String>(body, "$.items[0].lastFour") shouldBe scene.mobile.takeLast(4)
            JsonPath.read<List<String>>(body, "$.channels") shouldBe listOf("whatsapp")
            JsonPath.read<String>(body, "$.language") shouldBe "hi"
            JsonPath.read<Boolean>(body, "$.sensitive") shouldBe false
        }

        /** The patient on [phone] asks for a code sent to [mobile], tries a wrong one, then the right one; returns the opening. */
        private fun openWithCode(
            phone: Phone,
            mobile: String,
        ): String {
            val sent = phone.post("/code") { param("lang", "en") }.andExpect { status { isSeeOther() } }.location()
            val sentId = sent.substringAfter("sent=").substringBefore('#')
            phone.get(sent.substringBefore('#').removePrefix(phone.path)).andExpect {
                status { isOk() }
                content { string(containsString("A code was sent to the number ending ${mobile.takeLast(4)} by WhatsApp.")) }
            }
            val code = awaitMessage(mobile, CODE).parameters.getValue("code")
            phone.post("/open") { codeForm(sentId, wrong(code)) }.andExpect {
                status { isBadRequest() }
                content { string(containsString("The code is wrong.")) }
            }
            val opened =
                phone.post("/open") { codeForm(sentId, code) }.andExpect {
                    status { isOk() }
                    content { string(containsString("Your report is ready")) }
                    content { string(containsString("T. P., ")) }
                    content { string(containsString("Test CBC")) }
                    content { string(containsString("Dr Fixture Signatory")) }
                }
            return opening(opened)
        }

        @Test
        @Verifies("REQ-REPT-013", "REQ-REPT-015")
        fun `while the lab amends a report, its link shows and gives no version`() {
            val (scene, lab) = patient(birth = mapOf("birthYear" to BIRTH_YEAR), purposes = listOf(WHATSAPP_PURPOSE))
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)
            val phone = Phone(awaitMessage(scene.mobile, READY).parameters.getValue("link").removePrefix(PATIENT_PAGES))
            val opening = openWithCode(phone, scene.mobile)

            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val details = mvc.get("$REPORTS/${report.id}") { with(signatory) }.andReturn().response.contentAsString
            val wrong = listOf(JsonPath.read<String>(details, "$.tests[0].testResultId"))
            mvc
                .post("$REPORTS/${report.id}/amendment") {
                    json(signatory, mapOf("reason" to "Entered for the wrong sample", "testResultIds" to wrong))
                }.andExpect { status { isOk() } }

            phone.post("/report") { param("opening", opening) }.andExpect {
                status { isOk() }
                content { string(containsString("The lab is correcting this report")) }
                content { string(not(containsString("Download the report"))) }
                content { string(not(containsString("Dr Fixture Signatory"))) }
            }
            phone.post("/report.pdf") { param("opening", opening) }.andExpect {
                status { isConflict() }
                content { contentTypeCompatibleWith(MediaType.TEXT_HTML) }
                content { string(containsString("The lab is correcting this report")) }
            }
        }

        @Test
        @Verifies("REQ-REPT-013")
        fun `five wrong dates of birth in a row lock the link for an hour, and then the right one opens it`() {
            val (scene, lab) = patient(birth = mapOf("dateOfBirth" to "1985-03-27"), purposes = listOf(SMS_PURPOSE))
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)
            val message = awaitMessage(scene.mobile, READY)
            message.channel shouldBe MessageChannel.SMS
            val phone = Phone(message.parameters.getValue("link").removePrefix(PATIENT_PAGES))

            phone.get().andExpect {
                status { isOk() }
                content { string(containsString("To open your report, enter your date of birth.")) }
                content { string(not(containsString("Send code"))) }
            }
            phone.post("/birth-date") { birthDate("31", "2", "1985") }.andExpect {
                status { isBadRequest() }
                content { string(containsString("Enter your date of birth as a day, a month and a year.")) }
            }
            repeat(MAX_TRIES - 1) {
                phone.post("/birth-date") { birthDate("28", "3", "1985") }.andExpect {
                    status { isBadRequest() }
                    content { string(containsString("doesn&#39;t match the lab&#39;s record")) }
                }
            }
            phone.post("/birth-date") { birthDate("28", "3", "1985") }.andExpect {
                status { isUnprocessableContent() }
                content { string(containsString("The link is locked for an hour")) }
            }
            phone.post("/birth-date") { birthDate("27", "3", "1985") }.andExpect {
                status { isUnprocessableContent() }
                content { string(containsString("The link is locked for an hour")) }
            }
            // A code is no way round the date of birth.
            phone.post("/code") { param("lang", "en") }.andExpect { status { isNotFound() } }

            TestDatabase.executeAsOwner(
                "update reporting.delivery set locked_until = now() - interval '1 minute' where patient_id = '${scene.patient}'",
            )
            phone.post("/birth-date") { birthDate("27", "03", "1985") }.andExpect {
                status { isOk() }
                content { string(containsString("Your report is ready")) }
            }

            // The third lock since the link last opened closes it for good.
            TestDatabase.executeAsOwner("update reporting.delivery set locks = 2 where patient_id = '${scene.patient}'")
            repeat(MAX_TRIES) { phone.post("/birth-date") { birthDate("28", "3", "1985") } }
            phone.get().andExpect { content { string(containsString("The link is closed")) } }
            phone.post("/birth-date") { birthDate("27", "3", "1985") }.andExpect {
                status { isUnprocessableContent() }
                content { string(containsString("The link is closed")) }
            }
        }

        @Test
        @Verifies("REQ-REPT-012")
        fun `the desk sends a report by a channel the patient agreed to, never another, once the lab turns off sending on its own`() {
            val (scene, lab) = patient(birth = mapOf("birthYear" to BIRTH_YEAR), purposes = listOf(WHATSAPP_PURPOSE))
            turnOffSendingOnItsOwn(labs.staff(lab.tenant, StandardRole.LAB_ADMIN), scene.desk)

            val report = reports.ready(lab, scene.patient)
            deliver(scene.desk, report, "whatsapp").andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("REPORTING_REPORT_NOT_AUTHORISED") }
            }
            reports.sign(lab, report.id)
            deliveries(scene.desk, report).let { JsonPath.read<List<Any>>(it, "$.items").size shouldBe 0 }
            messages.sentTo(scene.mobile).map { it.template } shouldNotContain READY

            deliver(scene.desk, report, "sms").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("REPORTING_NO_CHANNEL_CONSENT") }
            }
            deliver(scene.desk, report, "whatsapp", mobile = 3).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("REPORTING_MOBILE_NOT_ON_RECORD") }
            }
            deliver(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), report, "whatsapp").andExpect { status { isForbidden() } }
            val key = UUID.randomUUID()
            val first =
                deliver(scene.desk, report, "whatsapp", key = key).andExpect {
                    status { isCreated() }
                    jsonPath("$.automatic") { value(false) }
                    jsonPath("$.versionNumber") { value(1) }
                    jsonPath("$.status") { value("queued") }
                }.andReturn().response.contentAsString
            val replay =
                deliver(scene.desk, report, "whatsapp", key = key).andExpect {
                    status { isCreated() }
                }.andReturn().response.contentAsString
            JsonPath.read<String>(replay, "$.id") shouldBe JsonPath.read(first, "$.id")
            awaitMessage(scene.mobile, READY).channel shouldBe MessageChannel.WHATSAPP
            val listed = deliveries(scene.desk, report)
            JsonPath.read<List<Any>>(listed, "$.items").size shouldBe 1
            JsonPath.read<String>(listed, "$.items[0].sentBy") shouldStartWith "Staff "
        }

        /** The lab [admin] turns off sending on its own, which the [desk] may not change back. */
        private fun turnOffSendingOnItsOwn(
            admin: RequestPostProcessor,
            desk: RequestPostProcessor,
        ) {
            mvc.get(SETTINGS) { with(admin) }.andExpect {
                status { isOk() }
                header { string("ETag", "\"0\"") }
                jsonPath("$.automatic") { value(true) }
                jsonPath("$.linkDays") { value(DEFAULT_DAYS) }
                jsonPath("$.version") { value(0) }
            }
            mvc.put(SETTINGS) {
                json(admin, mapOf("automatic" to false, "linkDays" to 0))
                header("If-Match", "\"0\"")
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PLATFORM_INVALID_REQUEST") }
            }
            mvc.put(SETTINGS) {
                json(admin, mapOf("automatic" to false, "linkDays" to 7))
                header("If-Match", "\"0\"")
            }.andExpect {
                status { isOk() }
                header { string("ETag", "\"1\"") }
                jsonPath("$.version") { value(1) }
            }
            mvc.put(SETTINGS) {
                json(admin, mapOf("automatic" to true, "linkDays" to 7))
                header("If-Match", "\"0\"")
            }.andExpect {
                status { isPreconditionFailed() }
            }
            mvc.put(SETTINGS) {
                json(desk, mapOf("automatic" to true, "linkDays" to 7))
                header("If-Match", "\"1\"")
            }.andExpect {
                status { isForbidden() }
            }
        }

        @Test
        @Verifies("REQ-REPT-012")
        fun `a sensitive test's report never goes out on its own, though the desk may send it`() {
            val (scene, lab) = patient(birth = mapOf("birthYear" to BIRTH_YEAR), purposes = listOf(WHATSAPP_PURPOSE), sensitive = true)
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)

            await().atMost(WAIT).until { "reporting.delivery.withheld" in labs.audited(lab.tenant, "reporting") }
            messages.sentTo(scene.mobile).map { it.template } shouldNotContain READY
            deliveries(scene.desk, report).let { JsonPath.read<Boolean>(it, "$.sensitive") shouldBe true }
            deliver(scene.desk, report, "whatsapp").andExpect { status { isCreated() } }
            awaitMessage(scene.mobile, READY)
        }

        @Test
        @Verifies("REQ-REPT-014")
        fun `a signed report is held while its visit's bill is due, and goes out on its own once it is paid`() {
            val (scene, lab) = patient(birth = mapOf("birthYear" to BIRTH_YEAR), purposes = listOf(WHATSAPP_PURPOSE))
            holdForDues(labs.staff(lab.tenant, StandardRole.LAB_ADMIN))
            val report = reports.ready(lab, scene.patient)
            val bill = bill(scene.desk, report)
            reports.sign(lab, report.id)

            await().atMost(WAIT).until { "reporting.delivery.withheld" in labs.audited(lab.tenant, "reporting") }
            messages.sentTo(scene.mobile).map { it.template } shouldNotContain READY
            val held = deliveries(scene.desk, report)
            JsonPath.read<String>(held, "$.heldFor") shouldBe "dues"
            JsonPath.read<Number>(held, "$.heldForDuesPaise").toLong() shouldBe bill.second
            deliver(scene.desk, report, "whatsapp").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("REPORTING_REPORT_HELD_FOR_DUES") }
            }

            mvc.post("$BILLS/${bill.first}/payments") { json(scene.desk, mapOf("method" to "cash", "amountPaise" to bill.second)) }
                .andExpect { status { isCreated() } }
            awaitMessage(scene.mobile, READY).channel shouldBe MessageChannel.WHATSAPP
            JsonPath.read<Map<String, Any>>(deliveries(scene.desk, report), "$").containsKey("heldFor") shouldBe false
        }

        @Test
        @Verifies("REQ-REPT-043")
        fun `a routine report signed in the lab's quiet hours waits for their end, unless the desk sends it`() {
            val (scene, lab) = patient(birth = mapOf("birthYear" to BIRTH_YEAR), purposes = listOf(WHATSAPP_PURPOSE))
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val now = ZonedDateTime.now(IST)
            val quiet = mapOf("from" to HOURS.format(now.minusHours(1)), "until" to HOURS.format(now.plusHours(2)))
            quietHours(admin, version = 0, mapOf("from" to "22:00", "until" to "22:00")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("quietHours.until") }
            }
            quietHours(admin, version = 0, quiet).andExpect {
                status { isOk() }
                jsonPath("$.quietHours.until") { value(quiet.getValue("until")) }
            }
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)

            await().atMost(WAIT).until { "reporting.delivery.queued" in labs.audited(lab.tenant, "reporting") }
            await().during(Duration.ofSeconds(2)).atMost(WAIT).until { messages.sentTo(scene.mobile).none { it.template == READY } }
            deliver(scene.desk, report, "whatsapp").andExpect { status { isCreated() } }
            awaitMessage(scene.mobile, READY)

            quietHours(admin, version = 1, null).andExpect { jsonPath("$.quietHours") { doesNotExist() } }
        }

        private fun quietHours(
            admin: RequestPostProcessor,
            version: Int,
            hours: Map<String, String>?,
        ): ResultActionsDsl =
            mvc.put(SETTINGS) {
                json(admin, listOfNotNull("automatic" to true, "linkDays" to DEFAULT_DAYS, hours?.let { "quietHours" to it }).toMap())
                header("If-Match", "\"$version\"")
            }

        @Test
        @Verifies("REQ-REPT-014")
        fun `while reports are held for dues, a visit with no bill or a cancelled one is held too`() {
            val (scene, lab) = patient(birth = mapOf("birthYear" to BIRTH_YEAR), purposes = listOf(WHATSAPP_PURPOSE))
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            holdForDues(admin)
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)

            // Not billing the visit is no way round the hold.
            await().atMost(WAIT).until { "reporting.delivery.withheld" in labs.audited(lab.tenant, "reporting") }
            deliveries(scene.desk, report).let {
                JsonPath.read<String>(it, "$.heldFor") shouldBe "not-billed"
                JsonPath.read<Map<String, Any>>(it, "$").containsKey("heldForDuesPaise") shouldBe false
            }
            deliver(scene.desk, report, "whatsapp").andExpect { jsonPath("$.code") { value("REPORTING_REPORT_HELD_FOR_DUES") } }

            val bill = bill(scene.desk, report)
            deliveries(scene.desk, report).let {
                JsonPath.read<String>(it, "$.heldFor") shouldBe "dues"
                JsonPath.read<Number>(it, "$.heldForDuesPaise").toLong() shouldBe bill.second
            }

            // Nor is cancelling its bill, which leaves nothing due.
            mvc.post(REFUNDS) { json(admin, mapOf("billId" to bill.first, "kind" to "cancellation", "reason" to "Billed by mistake")) }
                .andExpect {
                    status { isCreated() }
                    jsonPath("$.status") { value("issued") }
                }
            JsonPath.read<String>(deliveries(scene.desk, report), "$.heldFor") shouldBe "bill-cancelled"
            deliver(scene.desk, report, "whatsapp").andExpect { jsonPath("$.code") { value("REPORTING_REPORT_HELD_FOR_DUES") } }
            messages.sentTo(scene.mobile).map { it.template } shouldNotContain READY
        }

        @Test
        @Verifies("REQ-REPT-014", "REQ-PRIC-008")
        fun `a report whose payer settles later is not held for dues`() {
            val (scene, lab) = patient(birth = mapOf("birthYear" to BIRTH_YEAR), purposes = listOf(WHATSAPP_PURPOSE))
            holdForDues(labs.staff(lab.tenant, StandardRole.LAB_ADMIN))
            val card = labs.rateCard(lab.tenant, "Acme Steel", mapOf(lab.cbc to 40_000L), kind = "corporate", onCredit = true)
            val report = reports.ready(lab, scene.patient, rateCard = card)
            bill(scene.desk, report)
            reports.sign(lab, report.id)

            awaitMessage(scene.mobile, READY)
            JsonPath.read<Map<String, Any>>(deliveries(scene.desk, report), "$").containsKey("heldFor") shouldBe false
        }

        @Test
        @Verifies("REQ-REPT-014")
        fun `a report with a critical value is never held for dues`() {
            val (scene, lab) = patient(birth = mapOf("birthYear" to BIRTH_YEAR), purposes = listOf(WHATSAPP_PURPOSE))
            holdForDues(labs.staff(lab.tenant, StandardRole.LAB_ADMIN))
            val critical = labs.pricedTest(lab.tenant, "CRIT", CRITICAL_PAISE, parameters = TestCatalog.CRITICAL_HAEMOGLOBIN)
            val report = reports.ready(lab, scene.patient, critical, "CRIT", listOf("HB" to "6.0"))
            bill(scene.desk, report)
            reports.sign(lab, report.id)

            awaitMessage(scene.mobile, READY)
            JsonPath.read<Map<String, Any>>(deliveries(scene.desk, report), "$").containsKey("heldForDuesPaise") shouldBe false
        }

        /** The lab [admin] has signed reports held for dues, still sending them on their own. */
        private fun holdForDues(admin: RequestPostProcessor) {
            mvc.put(SETTINGS) {
                json(admin, mapOf("automatic" to true, "linkDays" to DEFAULT_DAYS, "holdForDues" to true))
                header("If-Match", "\"0\"")
            }.andExpect {
                status { isOk() }
                jsonPath("$.holdForDues") { value(true) }
            }
        }

        /** The bill [desk] issues for [report]'s visit: its ID and what is due on it. */
        private fun bill(
            desk: RequestPostProcessor,
            report: ReadyReport,
        ): Pair<UUID, Long> {
            val body =
                mvc
                    .post(BILLS) { json(desk, mapOf("visitId" to report.visitId)) }
                    .andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString
            return UUID.fromString(JsonPath.read(body, "$.id")) to JsonPath.read<Number>(body, "$.totalPaise").toLong()
        }

        @Test
        @Verifies("REQ-REPT-012")
        fun `a visit with no report yet has no deliveries, and that is no error`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)

            mvc.get("$VISITS/$visit/deliveries") { with(desk) }.andExpect {
                status { isOk() }
                jsonPath("$.reportId") { doesNotExist() }
                jsonPath("$.reportStatus") { doesNotExist() }
                jsonPath("$.items.length()") { value(0) }
                jsonPath("$.mobiles.length()") { value(0) }
            }
            mvc
                .post("$VISITS/$visit/deliveries") { json(desk, mapOf("channel" to "whatsapp", "mobile" to 0, "language" to "en")) }
                .andExpect { status { isNotFound() } }
        }

        @Test
        @Verifies("REQ-REPT-029")
        fun `a link the desk withdraws opens nothing from then on, and withdrawing it again changes nothing`() {
            val (scene, lab) = patient(birth = mapOf("dateOfBirth" to "1985-03-27"), purposes = listOf(SMS_PURPOSE))
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)
            val phone = Phone(awaitMessage(scene.mobile, READY).parameters.getValue("link").removePrefix(PATIENT_PAGES))
            phone.post("/birth-date") { birthDate("27", "3", "1985") }.andExpect { status { isOk() } }
            val delivery = JsonPath.read<String>(awaitDeliveries(scene.desk, report) { true }, "$.items[0].id")
            val withdrawal = "$VISITS/${report.visitId}/deliveries/$delivery/withdrawal"

            fun withdraw(
                path: String,
                staff: RequestPostProcessor = scene.desk,
            ) = mvc.put(path) {
                with(staff)
                with(csrfToken())
            }

            withdraw(withdrawal, labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)).andExpect { status { isForbidden() } }
            withdraw("$VISITS/${report.visitId}/deliveries/${UUID.randomUUID()}/withdrawal").andExpect { status { isNotFound() } }
            repeat(2) {
                withdraw(withdrawal).andExpect {
                    status { isOk() }
                    jsonPath("$.items[0].withdrawnAt") { exists() }
                }
            }

            phone.get().andExpect {
                status { isNotFound() }
                content { string(containsString("This link doesn&#39;t work")) }
            }
            phone.post("/birth-date") { birthDate("27", "3", "1985") }.andExpect { status { isNotFound() } }
            labs.audited(lab.tenant, "reporting").count { it == "reporting.delivery.withdrawn" } shouldBe 1
        }

        @Test
        @Verifies("REQ-IDEN-017", "REQ-REPT-029")
        fun `a number taken off the record opens nothing it was sent, and one added gets the report`() {
            val (scene, lab) = patient(birth = mapOf("dateOfBirth" to "1985-03-27"), purposes = listOf(SMS_PURPOSE))
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)
            val sent = awaitMessage(scene.mobile, READY)
            val phone = Phone(sent.parameters.getValue("link").removePrefix(PATIENT_PAGES))
            val privacy = sent.parameters.getValue("privacy").removePrefix(PATIENT_PAGES)
            phone.get().andExpect { status { isOk() } }
            mvc.get(privacy).andExpect { status { isOk() } }
            val right = scenes.nextPerson().mobile

            mvc
                .put("/api/v1/identity/patients/${scene.patient}/contacts") {
                    json(
                        scene.desk,
                        mapOf("contacts" to listOf(mapOf("mobile" to right, "relationship" to "self")), "reason" to "One digit was wrong"),
                    )
                    header("If-Match", "\"1\"")
                }.andExpect { status { isOk() } }

            val body = awaitDeliveries(scene.desk, report) { JsonPath.read<List<Any>>(it, "$.items[?(@.withdrawnAt)]").size == 1 }
            JsonPath.read<List<String>>(body, "$.mobiles[*].lastFour") shouldBe listOf(right.takeLast(4))
            phone.get().andExpect { status { isNotFound() } }
            await().atMost(WAIT).untilAsserted { mvc.get(privacy).andExpect { status { isNotFound() } } }
            deliver(scene.desk, report, "sms").andExpect { status { isCreated() } }
            val again = awaitMessage(right, READY).parameters
            Phone(again.getValue("link").removePrefix(PATIENT_PAGES)).get().andExpect { status { isOk() } }
            mvc.get(again.getValue("privacy").removePrefix(PATIENT_PAGES)).andExpect { status { isOk() } }
        }

        @Test
        @Verifies("REQ-REPT-013")
        fun `a link that names no delivery opens nothing`() {
            Phone("/d/${"A".repeat(TOKEN_LENGTH)}").get().andExpect {
                status { isNotFound() }
                content { string(containsString("This link doesn&#39;t work")) }
            }
        }

        /** A lab with a patient registered with [birth] and a mobile of their own, who agreed to [purposes] in [language]. */
        private fun patient(
            birth: Map<String, Any>,
            purposes: List<String>,
            language: String = "en",
            sensitive: Boolean = false,
        ): Pair<ConsentScene, ResultsLab> {
            val lab = reports.lab(sensitive)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            scenes.publishNotice(admin, ifMatch = 0)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val mobile = scenes.nextPerson().mobile
            val patient =
                UUID.fromString(
                    JsonPath.read(
                        mvc
                            .post("/api/v1/identity/patients") {
                                json(
                                    desk,
                                    mapOf(
                                        "fullName" to "Test Patient",
                                        "sex" to "female",
                                        "birth" to birth,
                                        "contacts" to listOf(mapOf("mobile" to mobile, "relationship" to "self")),
                                    ),
                                )
                            }.andExpect { status { isCreated() } }
                            .andReturn()
                            .response.contentAsString,
                        "$.id",
                    ),
                )
            val scene = ConsentScene(lab.tenant, admin, desk, patient, mobile)
            scenes.consent(scene, listOf("testing-and-reporting") + purposes, language)
            return scene to lab
        }

        private fun awaitMessage(
            mobile: String,
            template: String,
        ) = run {
            var found: com.labos.integration.internal.adapters.RenderedMessage? = null
            await().atMost(WAIT).until {
                found = messages.sentTo(mobile).firstOrNull { it.template == template }
                found != null
            }
            checkNotNull(found)
        }

        private fun deliveries(
            staff: RequestPostProcessor,
            report: ReadyReport,
        ): String =
            mvc
                .get("$VISITS/${report.visitId}/deliveries") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString

        private fun awaitDeliveries(
            staff: RequestPostProcessor,
            report: ReadyReport,
            check: (String) -> Boolean,
        ): String {
            var body = ""
            await().atMost(WAIT).until {
                messages.deliverQueued()
                body = deliveries(staff, report)
                JsonPath.read<List<Any>>(body, "$.items").isNotEmpty() && check(body)
            }
            return body
        }

        private fun deliver(
            staff: RequestPostProcessor,
            report: ReadyReport,
            channel: String,
            mobile: Int = 0,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post("$VISITS/${report.visitId}/deliveries") {
                json(staff, mapOf("channel" to channel, "mobile" to mobile, "language" to "en"), key)
            }

        private fun MockHttpServletRequestDsl.json(
            staff: RequestPostProcessor,
            body: Any,
            key: UUID = UUID.randomUUID(),
        ) = scenes.sendJson(this, staff, body, key)

        private fun MockHttpServletRequestDsl.codeForm(
            sent: String,
            code: String,
        ) {
            param("lang", "en")
            param("sent", sent)
            param("code", code)
        }

        private fun MockHttpServletRequestDsl.birthDate(
            day: String,
            month: String,
            year: String,
        ) {
            param("lang", "en")
            param("day", day)
            param("month", month)
            param("year", year)
        }

        private fun wrong(code: String): String = if (code == "000000") "000001" else "000000"

        private fun opening(page: ResultActionsDsl): String =
            checkNotNull(OPENING.find(page.andReturn().response.contentAsString)?.groupValues?.get(1)) { "The page carries no opening" }

        private fun ResultActionsDsl.location(): String = checkNotNull(andReturn().response.getHeader("Location"))

        /** The patient's phone, at an address of its own, as the rate limits see it. */
        private inner class Phone(
            val path: String,
        ) {
            private val ip = "203.0.113.${ADDRESSES.incrementAndGet() % ADDRESS_RANGE + 1}"
            private val fromPhone = RequestPostProcessor { request -> request.apply { remoteAddr = ip } }

            fun get(suffix: String = ""): ResultActionsDsl =
                mvc.get(path + suffix) { with(fromPhone) }.andExpect { content { string(not(containsString(MISSING_MESSAGE))) } }

            fun post(
                suffix: String,
                form: MockHttpServletRequestDsl.() -> Unit,
            ): ResultActionsDsl =
                mvc
                    .post(path + suffix) {
                        with(fromPhone)
                        contentType = MediaType.APPLICATION_FORM_URLENCODED
                        form()
                    }
        }

        private companion object {
            const val VISITS = "/api/v1/reporting/visits"
            const val REPORTS = "/api/v1/reporting/reports"
            const val SETTINGS = "/api/v1/reporting/delivery-settings"
            val IST: ZoneId = ZoneId.of("Asia/Kolkata")
            val HOURS: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
            const val BILLS = "/api/v1/billing/bills"
            const val REFUNDS = "/api/v1/billing/refunds"
            const val CRITICAL_PAISE = 25_000L
            const val PATIENT_PAGES = "https://patient.example.invalid"
            const val READY = "reporting.report-ready"
            const val CODE = "reporting.report-code"
            const val WHATSAPP_PURPOSE = "report-by-whatsapp"
            const val SMS_PURPOSE = "report-by-sms"
            const val BIRTH_YEAR = 1985
            const val MAX_TRIES = 5
            const val DEFAULT_DAYS = 30
            const val TOKEN_LENGTH = 43
            const val OPENING_LENGTH = 22
            const val MISSING_MESSAGE = "??"
            const val ADDRESS_RANGE = 250
            val OPENING = Regex("""name="opening" value="([A-Za-z0-9_-]{22})"""")
            val ADDRESSES = AtomicInteger()
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
