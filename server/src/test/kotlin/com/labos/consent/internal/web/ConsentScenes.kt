package com.labos.consent.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.test.TestMessages
import com.labos.test.TestSignIn
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.synthetic.SyntheticPeople
import com.labos.testkit.synthetic.SyntheticPerson
import org.jooq.DSLContext
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** A lab with its notice published, its desk, and a patient registered with one mobile number. */
internal data class ConsentScene(
    val lab: TestTenant,
    val admin: RequestPostProcessor,
    val desk: RequestPostProcessor,
    val patient: UUID,
    val mobile: String,
)

/** Sets up labs and patients for the consent module's web tests, through the API as the desk would. */
@Component
internal class ConsentScenes(
    private val mvc: MockMvc,
    private val tenants: TestTenants,
    private val signIn: TestSignIn,
    private val json: JsonMapper,
    private val dsl: DSLContext,
    private val transactions: TransactionTemplate,
    private val messages: TestMessages,
) {
    fun scene(): ConsentScene {
        val lab = tenants.create()
        val admin = staff(lab, StandardRole.LAB_ADMIN)
        publishNotice(admin, ifMatch = 0)
        val desk = staff(lab, StandardRole.FRONT_DESK)
        val mobile = nextPerson().mobile
        return ConsentScene(lab, admin, desk, register(desk, mobile), mobile)
    }

    /** Someone no other test has used, so no two tests share a mobile number. */
    fun nextPerson(): SyntheticPerson = synchronized(PEOPLE) { PEOPLE.next() }

    fun staff(
        lab: TestTenant,
        role: StandardRole,
    ): RequestPostProcessor = signIn.asStaff(lab, tenants.addStaff(lab, role))

    fun publishNotice(
        admin: RequestPostProcessor,
        ifMatch: Int,
    ) {
        mvc
            .post("$NOTICES/patient/versions") {
                sendJson(this, admin, mapOf("templateVersion" to 2, "details" to NOTICE_DETAILS))
                header("If-Match", "\"$ifMatch\"")
            }.andExpect { status { isCreated() } }
    }

    /**
     * Registers a patient with [mobile] as their own number, or with none; and with [labReference],
     * the ID the lab's own LIS gave them, if there is one.
     */
    fun register(
        desk: RequestPostProcessor,
        mobile: String?,
        labReference: String? = null,
    ): UUID = register(desk, BIRTH_YEAR, listOfNotNull(mobile?.let { it to "self" }), labReference)

    /** Registers a patient born in [birthYear], with each of [contacts], a number and whose it is, on their record. */
    fun register(
        desk: RequestPostProcessor,
        birthYear: Int,
        contacts: List<Pair<String, String>>,
        labReference: String? = null,
    ): UUID =
        mvc
            .post("/api/v1/identity/patients") {
                sendJson(
                    this,
                    desk,
                    mapOf(
                        "fullName" to "Test Patient",
                        "sex" to "female",
                        "birth" to mapOf("birthYear" to birthYear),
                        "contacts" to contacts.map { (mobile, whose) -> mapOf("mobile" to mobile, "relationship" to whose) },
                    ) + listOfNotNull(labReference?.let { "labReference" to it }),
                )
            }.andExpect { status { isCreated() } }
            .id()

    /** Has [scene]'s patient consent at the desk to [purposes] of the notice, confirmed by a code sent to their number, in [language]. */
    fun consent(
        scene: ConsentScene,
        purposes: List<String>,
        language: String = "en",
    ) {
        val (check, code) = deskCode(scene, language)
        val choices =
            mapOf(
                "noticeVersion" to 1,
                "language" to language,
                "purposes" to purposes,
                "mobileCheckId" to check,
                "code" to code,
            )
        mvc
            .post("$PATIENTS/${scene.patient}/captures") { sendJson(this, scene.desk, choices) }
            .andExpect { status { isCreated() } }
    }

    /**
     * Has [scene]'s patient answer an invitation by QR code on their own phone, choosing [purposes]
     * and confirming with the code sent to their number.
     */
    fun answerByQr(
        scene: ConsentScene,
        purposes: List<String>,
    ) {
        val issued =
            mvc
                .post("$PATIENTS/${scene.patient}/invitations") { sendJson(this, scene.desk, mapOf("channel" to "qr")) }
                .andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        val page = JsonPath.read<String>(issued, "$.link").removePrefix(PATIENT_PAGES)
        val phone =
            RequestPostProcessor { request ->
                request.apply { remoteAddr = "192.0.2.${PHONES.incrementAndGet() % PHONE_RANGE + 1}" }
            }
        val choices: MockHttpServletRequestDsl.() -> Unit = {
            with(phone)
            contentType = MediaType.APPLICATION_FORM_URLENCODED
            param("lang", "en")
            param("notice", "1")
            purposes.forEach { param("purpose", it) }
            param("mobile", "0")
            param("via", "sms")
        }
        val confirm =
            mvc
                .post("$page/code") { choices() }
                .andExpect { status { isSeeOther() } }
                .andReturn()
                .response
                .getHeader("Location")
        val check = checkNotNull(confirm).substringAfter("check=").substringBefore('#')
        mvc
            .post(page) {
                choices()
                param("check", check)
                param("code", messages.latestCode(scene.mobile))
            }.andExpect { status { isSeeOther() } }
    }

    /** Has the desk send [scene]'s patient a code to their number, in [language]: the code's check, and the code they read out. */
    fun deskCode(
        scene: ConsentScene,
        language: String = "en",
    ): Pair<UUID, String> {
        val check =
            mvc
                .post("$PATIENTS/${scene.patient}/mobile-checks") {
                    sendJson(this, scene.desk, mapOf("mobile" to scene.mobile, "channel" to "sms", "language" to language))
                }.andExpect { status { isCreated() } }
                .id()
        return check to messages.latestCode(scene.mobile)
    }

    /** Makes [request] send [body] as [staff], with a new idempotency key unless given [key]. */
    fun sendJson(
        request: MockHttpServletRequestDsl,
        staff: RequestPostProcessor,
        body: Any,
        key: UUID = UUID.randomUUID(),
    ) {
        with(request) {
            with(staff)
            with(csrfToken())
            header("Idempotency-Key", key)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }
    }

    /** The consent module's audit actions in [lab], oldest first, each with the type of actor that took it. */
    fun audited(lab: TestTenant): List<Pair<String, String>> =
        checkNotNull(
            lab.asSystem {
                transactions.execute {
                    dsl
                        .select(AUDIT_EVENT.ACTION, AUDIT_EVENT.ACTOR_TYPE)
                        .from(AUDIT_EVENT)
                        .where(AUDIT_EVENT.ACTION.startsWith("consent."))
                        .orderBy(AUDIT_EVENT.ID)
                        .fetch { (action, actor) -> action to actor }
                }
            },
        )

    companion object {
        /** The purposes of the test notice's latest version, in its order (consent/test-notices/patient). */
        val PURPOSES =
            arrayOf(
                "testing-and-reporting",
                "report-by-sms",
                "reminders",
                "report-by-whatsapp",
                "report-by-email",
                "bill-by-sms",
                "bill-by-whatsapp",
            )

        const val PATIENTS = "/api/v1/consent/patients"
        const val NOTICES = "/api/v1/consent/notices"
        private const val BIRTH_YEAR = 1980
        private const val PATIENT_PAGES = "https://patient.example.invalid"
        private const val PHONE_RANGE = 254
        private val PHONES = AtomicInteger()
        val NOTICE_DETAILS =
            mapOf(
                "fiduciaryName" to "Demo Diagnostics Private Limited",
                "fiduciaryAddress" to "12 Fixture Road, Pune",
                "contactEmail" to "privacy@demo.example",
                "contactPhone" to "+91 20 5550 0100",
            )

        /** One person from each synthetic household: no two share a mobile number. */
        private val PEOPLE: Iterator<SyntheticPerson> = SyntheticPeople().households().map { it.members.first() }.iterator()
    }
}

internal fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))
