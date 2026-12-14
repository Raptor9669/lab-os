package com.labos.identity.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.identity.PatientId
import com.labos.identity.events.PatientRegistered
import com.labos.identity.internal.domain.NameNormaliser
import com.labos.identity.internal.domain.Verhoeff
import com.labos.platform.StandardRole
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.platform.todayInIst
import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.test.probe.ProbeEventListener
import com.labos.testkit.Verifies
import com.labos.testkit.synthetic.Script
import com.labos.testkit.synthetic.SyntheticHousehold
import com.labos.testkit.synthetic.SyntheticPeople
import com.labos.testkit.synthetic.SyntheticPerson
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotContain
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.hasItems
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Duration
import java.util.UUID

@IntegrationTest
internal class PatientApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
        private val events: ProbeEventListener,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
        private val clock: Clock,
    ) {
        private val tenant by lazy { tenants.create() }
        private val frontDesk by lazy { staffOf(tenant, StandardRole.FRONT_DESK) }

        private val households = SyntheticPeople().households()

        /** The canary household: a mother and her son, who share one mobile number. */
        private val family: SyntheticHousehold = households.first()

        /** People whose name folds to one key in both scripts, so either script finds them. */
        private val people: List<SyntheticPerson> =
            households
                .drop(1)
                .flatMap { it.members }
                .filter { NameNormaliser.normalise(it.latinName.full).key == NameNormaliser.normalise(it.devanagariName.full).key }
                .take(PEOPLE)
                .toList()

        @Test
        @Verifies("REQ-SAAS-004")
        fun `a lab whose plan leaves out the patient index can't search, match, or register without a lab reference`() {
            val privacyKitOnly = tenants.create(plan = "comply")
            val desk = staffOf(privacyKitOnly, StandardRole.FRONT_DESK)

            listOf(
                register(desk, people[0].registration()),
                search(desk, people[0].latinName.given),
                matches(desk, people[0].registration()),
            ).forEach { response ->
                response.andExpect {
                    status { isForbidden() }
                    jsonPath("$.code") { value("PLATFORM_FEATURE_NOT_INCLUDED") }
                }
            }
            // The privacy kit still has its patients (ADR-036): registered with the ID the lab's LIS gave them, and opened.
            val patient = registered(desk, people[0].registration() + ("labReference" to "LAB-1"))
            mvc.get("$PATIENTS/${patient.id}") { with(desk) }.andExpect { status { isOk() } }
        }

        @Test
        @Verifies("REQ-IDEN-001")
        fun `each lab numbers its patients in turn, and the response says where the patient is and its version`() {
            val first = register(frontDesk, people[0].registration()).andExpect { status { isCreated() } }.andReturn().response
            val second = registered(frontDesk, people[1].registration())
            val otherLab = tenants.create()

            JsonPath.read<String>(first.contentAsString, "$.patientNumber") shouldBe "P00000001"
            first.getHeader("Location") shouldBe "/api/v1/identity/patients/${JsonPath.read<String>(first.contentAsString, "$.id")}"
            first.getHeader("ETag") shouldBe "\"1\""
            second.number shouldBe "P00000002"
            registered(staffOf(otherLab, StandardRole.FRONT_DESK), people[2].registration()).number shouldBe "P00000001"
        }

        @Test
        @Verifies("REQ-IDEN-001")
        fun `a retry of a registration gets the same patient, registered once`() {
            val key = UUID.randomUUID()
            val body = people[0].registration()

            val first = register(frontDesk, body, key).andReturn().response.contentAsString
            val retry =
                register(frontDesk, body, key)
                    .andExpect { header { string("Idempotent-Replayed", "true") } }
                    .andReturn()
                    .response.contentAsString

            retry shouldBe first
            tenant.patientCount() shouldBe 1
        }

        @Test
        fun `a registration comes back as it was entered`() {
            val person = people.first { it.dateOfBirth != null }
            val id = registered(frontDesk, person.registration(Script.DEVANAGARI)).id

            mvc.get("/api/v1/identity/patients/$id") { with(frontDesk) }.andExpect {
                status { isOk() }
                header { string("ETag", "\"1\"") }
                jsonPath("$.fullName") { value(person.devanagariName.full) }
                jsonPath("$.nameScript") { value("Deva") }
                jsonPath("$.sex") { value(person.sex.name.lowercase()) }
                jsonPath("$.birthDate.date") { value(person.dateOfBirth.toString()) }
                jsonPath("$.birthDate.precision") { value("exact") }
                jsonPath("$.contacts[0].mobile") { value(person.mobile) }
                jsonPath("$.contacts[0].relationship") { value("self") }
                jsonPath("$.address.pincode") { value(person.pincode) }
                jsonPath("$.version") { value(1) }
            }
        }

        @Test
        @Verifies("REQ-IDEN-008")
        fun `registering is audited, and listeners hear of it after commit with the ID only`() {
            val person = people[0]
            val id = registered(frontDesk, person.registration()).id

            val audited =
                tenant.asSystem {
                    transactions.execute {
                        dsl.fetchExists(AUDIT_EVENT, AUDIT_EVENT.ACTION.eq("identity.patient.registered").and(AUDIT_EVENT.ENTITY_ID.eq(id)))
                    }
                }
            audited shouldBe true

            val event =
                await()
                    .atMost(DELIVERY)
                    .until({ events.deliveredTo(tenant.tenantId, PatientRegistered::class.java) }, { it.isNotEmpty() })
                    .single()
            event.patientId shouldBe PatientId(id)
            val stored = storedEvent(event)
            stored shouldNotContain person.latinName.given
            stored shouldNotContain person.mobile
        }

        @Test
        @Verifies("REQ-IDEN-006")
        fun `an age gives a birth date estimated from today, and a year gives 1 July of it`() {
            val today = clock.todayInIst()
            val byAge = people[0].registration(birth = mapOf("age" to mapOf("value" to AGE, "unit" to "years")))
            val byYear = people[1].registration(birth = mapOf("birthYear" to YEAR))

            register(frontDesk, byAge).andExpect {
                jsonPath("$.birthDate.date") { value(today.minusYears(AGE.toLong()).toString()) }
                jsonPath("$.birthDate.precision") { value("estimated") }
                jsonPath("$.age.years") { value(AGE) }
            }
            register(frontDesk, byYear).andExpect {
                jsonPath("$.birthDate.date") { value("$YEAR-07-01") }
                jsonPath("$.birthDate.precision") { value("year") }
            }
        }

        @Test
        @Verifies("REQ-IDEN-004")
        fun `a registration with an Aadhaar number in it is refused, and nothing is stored`() {
            val aadhaar = "23456789012".let { it + Verhoeff.checkDigit(it) }.chunked(4).joinToString(" ")
            val body = people[0].registration(address = mapOf("line" to "House 7, Aadhaar $aadhaar"))

            register(frontDesk, body).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("IDENTITY_AADHAAR_NOT_ALLOWED") }
            }
            tenant.patientCount() shouldBe 0
        }

        @Test
        fun `invalid registrations are refused with a stable code`() {
            val bothDateAndAge = mapOf("dateOfBirth" to "1990-01-01", "age" to mapOf("value" to 30, "unit" to "years"))

            register(frontDesk, people[0].registration(birth = bothDateAndAge)).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("IDENTITY_BIRTH_INPUT_INVALID") }
            }
            register(frontDesk, people[0].registration(fullName = "Ravi 2")).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("IDENTITY_NAME_INVALID") }
            }
            register(
                frontDesk,
                people[0].registration(birth = mapOf("dateOfBirth" to clock.todayInIst().plusDays(1).toString())),
            ).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("IDENTITY_BIRTH_DATE_OUT_OF_RANGE") }
            }
            register(frontDesk, people[0].registration(contacts = listOf(mapOf("mobile" to "12345", "relationship" to "self")))).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("contacts[0].mobile") }
            }
            tenant.patientCount() shouldBe 0
        }

        @Test
        fun `only staff who may register can register, and every role may look patients up`() {
            val technologist = staffOf(tenant, StandardRole.TECHNOLOGIST)
            val id = registered(frontDesk, people[0].registration()).id

            register(technologist, people[1].registration()).andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_PERMISSION_DENIED") }
            }
            mvc.get("/api/v1/identity/patients/$id") { with(technologist) }.andExpect { status { isOk() } }
            search(technologist, people[0].mobile).andExpect { jsonPath("$.items.length()") { value(1) } }
        }

        @Test
        @Verifies("REQ-IDEN-007")
        fun `another lab's patient is found by neither ID, search nor matching`() {
            val person = people[0]
            val patient = registered(frontDesk, person.registration())
            val otherLab = signIn.asAdmin(tenants.create())

            mvc.get("/api/v1/identity/patients/${patient.id}") { with(otherLab) }.andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("PLATFORM_NOT_FOUND") }
            }
            listOf(person.mobile, patient.number, person.latinName.full).forEach { query ->
                search(otherLab, query).andExpect { jsonPath("$.items.length()") { value(0) } }
            }
            matches(otherLab, person.registration()).andExpect { jsonPath("$.items.length()") { value(0) } }
        }

        @Test
        @Verifies("REQ-IDEN-003")
        fun `a family shares one mobile number, and the number finds every one of them`() {
            val ids = family.members.map { member -> registered(frontDesk, member.registration()).id.toString() }

            search(frontDesk, "+91 ${family.mobile}").andExpect {
                status { isOk() }
                jsonPath("$.items[*].id") { value(containsInAnyOrder(*ids.toTypedArray())) }
                jsonPath("$.items[0].mobileEndings[0]") { value(family.mobile.takeLast(4)) }
            }
        }

        @Test
        @Verifies("REQ-IDEN-002")
        fun `a name typed in either script finds a patient registered in the other`() {
            val inDevanagari = people[0]
            val inLatin = people[1]
            val devanagariId = registered(frontDesk, inDevanagari.registration(Script.DEVANAGARI)).id
            val latinId = registered(frontDesk, inLatin.registration(Script.LATIN)).id

            search(frontDesk, inDevanagari.latinName.full).andExpect {
                jsonPath("$.items[*].id") { value(hasItems(devanagariId.toString())) }
            }
            search(frontDesk, inLatin.devanagariName.full).andExpect { jsonPath("$.items[*].id") { value(hasItems(latinId.toString())) } }
            search(frontDesk, inDevanagari.latinName.given.take(PREFIX)).andExpect {
                jsonPath("$.items[*].id") { value(hasItems(devanagariId.toString())) }
            }
        }

        @Test
        fun `a patient ID finds that patient, with or without the zeros`() {
            val patient = registered(frontDesk, people[0].registration())

            search(frontDesk, "P" + patient.number.drop(1).trimStart('0')).andExpect {
                jsonPath("$.items.length()") { value(1) }
                jsonPath("$.items[0].id") { value(patient.id.toString()) }
            }
        }

        @Test
        fun `search pages through every match exactly once`() {
            val family = people[0].latinName.family ?: "Sharma"
            val ids =
                people.take(SAME_FAMILY).map { person ->
                    registered(frontDesk, person.registration(fullName = "${person.latinName.given} $family")).id.toString()
                }

            val pages = generateSequence(searchPage(family, cursor = null)) { page -> page.next?.let { searchPage(family, it) } }.toList()

            pages.map { it.ids.size } shouldBe listOf(PAGE, PAGE, SAME_FAMILY - 2 * PAGE)
            pages.flatMap { it.ids } shouldContainExactlyInAnyOrder ids
        }

        @Test
        @Verifies("REQ-IDEN-005")
        fun `the same person registered in the other script is a likely match, and registering again still creates a new patient`() {
            val person = people.first { it.dateOfBirth != null }
            val first = registered(frontDesk, person.registration(Script.LATIN))

            matches(frontDesk, person.registration(Script.DEVANAGARI)).andExpect {
                status { isOk() }
                jsonPath("$.items[0].patient.id") { value(first.id.toString()) }
                jsonPath("$.items[0].strength") { value("likely") }
                jsonPath("$.items[0].reasons") { value(hasItems("similar_name", "same_birth_date", "shared_mobile", "same_pincode")) }
            }
            val second = registered(frontDesk, person.registration(Script.DEVANAGARI))

            second.id shouldNotBe first.id
            tenant.patientCount() shouldBe 2
        }

        @Test
        @Verifies("REQ-IDEN-005")
        fun `family members who share a mobile number are not likely matches of each other`() {
            val (mother, son) = family.members
            val motherId = registered(frontDesk, mother.registration()).id
            registered(frontDesk, son.registration())

            val response = matches(frontDesk, mother.registration(Script.DEVANAGARI)).andReturn().response.contentAsString

            JsonPath.read<List<String>>(response, "$.items[?(@.strength == 'likely')].patient.id") shouldBe listOf(motherId.toString())
        }

        private data class Registered(
            val id: UUID,
            val number: String,
        )

        private data class Page(
            val ids: List<String>,
            val next: String?,
        )

        private fun staffOf(
            tenant: TestTenant,
            role: StandardRole,
        ): RequestPostProcessor = signIn.asStaff(tenant, tenants.addStaff(tenant, role))

        private fun register(
            staff: RequestPostProcessor,
            body: Map<String, Any?>,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(PATIENTS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content = JSON.writeValueAsString(body)
            }

        private fun registered(
            staff: RequestPostProcessor,
            body: Map<String, Any?>,
        ): Registered {
            val response = register(staff, body).andExpect { status { isCreated() } }.andReturn().response.contentAsString
            return Registered(UUID.fromString(JsonPath.read(response, "$.id")), JsonPath.read(response, "$.patientNumber"))
        }

        private fun search(
            staff: RequestPostProcessor,
            query: String,
            limit: Int? = null,
            cursor: String? = null,
        ): ResultActionsDsl =
            mvc.post("/api/v1/identity/patient-searches") {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = JSON.writeValueAsString(mapOf("query" to query, "limit" to limit, "cursor" to cursor).filterValues { it != null })
            }

        private fun searchPage(
            query: String,
            cursor: String?,
        ): Page {
            val response = search(frontDesk, query, PAGE, cursor).andExpect { status { isOk() } }.andReturn().response.contentAsString
            val next = JsonPath.parse(response).read<Map<String, Any?>>("$")["nextCursor"] as String?
            return Page(JsonPath.read(response, "$.items[*].id"), next)
        }

        private fun matches(
            staff: RequestPostProcessor,
            body: Map<String, Any?>,
        ): ResultActionsDsl =
            mvc.post("/api/v1/identity/patient-matches") {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = JSON.writeValueAsString(body)
            }

        private fun TestTenant.patientCount(): Int =
            asSystem { checkNotNull(transactions.execute { dsl.fetchCount(dsl.selectOne().from("identity.patient")) }) }

        private fun storedEvent(event: PatientRegistered): String =
            dsl
                .select(DSL.field("serialized_event", String::class.java))
                .from("framework.event_publication")
                .where("serialized_event like ?", "%${event.eventId}%")
                .fetchAny()
                ?.value1()
                .orEmpty()

        /** The registration form for this person, as the staff web sends it. */
        private fun SyntheticPerson.registration(
            script: Script = registeredIn,
            fullName: String =
                when (script) {
                    Script.LATIN -> latinName.full
                    Script.DEVANAGARI -> devanagariName.full
                },
            birth: Map<String, Any?> =
                dateOfBirth?.let { mapOf("dateOfBirth" to it.toString()) }
                    ?: mapOf("birthYear" to clock.todayInIst().year - ageYears),
            contacts: List<Map<String, String>> = listOf(mapOf("mobile" to mobile, "relationship" to "self")),
            address: Map<String, String> = mapOf("pincode" to pincode),
        ): Map<String, Any?> =
            mapOf(
                "fullName" to fullName,
                "sex" to sex.name.lowercase(),
                "birth" to birth,
                "contacts" to contacts,
                "address" to address,
            )

        private companion object {
            const val PATIENTS = "/api/v1/identity/patients"
            const val PEOPLE = 12
            const val SAME_FAMILY = 5
            const val PAGE = 2
            const val PREFIX = 3
            const val AGE = 45
            const val YEAR = 1979
            val DELIVERY: Duration = Duration.ofSeconds(10)
            val JSON: JsonMapper = JsonMapper.builder().build()
        }
    }
