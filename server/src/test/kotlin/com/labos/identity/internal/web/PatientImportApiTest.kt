package com.labos.identity.internal.web

import com.labos.identity.events.PatientRegistered
import com.labos.identity.internal.db.jooq.Tables.PATIENT
import com.labos.identity.internal.db.jooq.Tables.PATIENT_IMPORT
import com.labos.platform.StandardRole
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import com.labos.testkit.synthetic.SyntheticPeople
import com.labos.testkit.synthetic.SyntheticPerson
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Importing a lab's patients from its own LIS (ADR-036). */
@IntegrationTest
@RecordApplicationEvents
@Verifies("REQ-IDEN-010")
internal class PatientImportApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        private val people = SyntheticPeople().people().take(4).toList()

        @Test
        fun `a Comply lab's admin imports its patients, and the desk finds each by their lab reference`() {
            val lab = tenants.create(plan = "comply")

            import(signIn.asAdmin(lab), csv(people[0] to "LAB-1", people[1] to "LAB-2", people[2] to "LAB-3")).andExpect {
                status { isOk() }
                jsonPath("$.added") { value(3) }
                jsonPath("$.known") { value(0) }
            }

            // In the order of the file, with the lab's next patient numbers.
            lab.patients() shouldContainExactly
                listOf("LAB-1" to "P00000001", "LAB-2" to "P00000002", "LAB-3" to "P00000003")
            lookUp(staffOf(lab, StandardRole.FRONT_DESK), "lab-2").andExpect {
                jsonPath("$.items[0].fullName") { value(people[1].latinName.full) }
                jsonPath("$.items[0].patientNumber") { value("P00000002") }
            }
            val (rows, added, importedBy) =
                lab.asSystem {
                    checkNotNull(
                        transactions.execute {
                            dsl.select(
                                PATIENT_IMPORT.ROW_COUNT,
                                PATIENT_IMPORT.ADDED,
                                PATIENT_IMPORT.IMPORTED_BY,
                            ).from(PATIENT_IMPORT).fetchSingle()
                        },
                    )
                }
            listOf(rows, added) shouldBe listOf(3, 3)
            importedBy shouldBe lab.adminUserId.value
            JSON.readTree(lab.auditDetails("identity.patient-list.imported").single())["added"].asInt() shouldBe 3
            // Nothing treats a lab's history as people who have just registered.
            events.stream(PatientRegistered::class.java).toList() shouldHaveSize 0
        }

        @Test
        fun `a patient Lab OS knows already is left as they are, so importing the same file again changes nothing`() {
            val lab = tenants.create(plan = "comply")
            val admin = signIn.asAdmin(lab)
            import(admin, csv(people[0] to "LAB-1")).andExpect { status { isOk() } }

            // The LIS spells the first patient differently now; Lab OS keeps what it has.
            val file = csv(people[3] to "lab-1", people[1] to "LAB-2", people[2] to "LAB-3")
            import(admin, file).andExpect {
                jsonPath("$.added") { value(2) }
                jsonPath("$.known") { value(1) }
            }
            import(admin, file).andExpect {
                jsonPath("$.added") { value(0) }
                jsonPath("$.known") { value(3) }
            }

            lab.patients().map { it.first } shouldContainExactly listOf("LAB-1", "LAB-2", "LAB-3")
            lookUp(admin, "LAB-1").andExpect { jsonPath("$.items[0].fullName") { value(people[0].latinName.full) } }
        }

        @Test
        fun `a retry with the same key imports once`() {
            val lab = tenants.create(plan = "comply")
            val key = UUID.randomUUID()
            val file = csv(people[0] to "LAB-1", people[1] to "LAB-2")

            repeat(2) {
                import(signIn.asAdmin(lab), file, key).andExpect {
                    status { isOk() }
                    jsonPath("$.added") { value(2) }
                }
            }

            lab.patients() shouldHaveSize 2
            lab.auditDetails("identity.patient-list.imported") shouldHaveSize 1
        }

        @Test
        fun `a file with an invalid row imports nothing, and the problem names each row and column`() {
            val lab = tenants.create(plan = "comply")
            val file = csv(people[0] to "LAB-1", people[1] to "LAB 2") + "LAB-3,${people[2].latinName.full},unknown,40,\n"

            import(signIn.asAdmin(lab), file).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("IDENTITY_PATIENT_IMPORT_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("rows[3].lab_reference", "rows[4].sex")) }
                jsonPath("$.errors[*].code") { value(contains("Format", "Format")) }
            }

            lab.patients() shouldHaveSize 0
            lab.auditDetails("identity.patient-list.imported") shouldHaveSize 0
        }

        @Test
        fun `only the lab admin imports patients`() {
            val lab = tenants.create(plan = "comply")

            import(staffOf(lab, StandardRole.FRONT_DESK), csv(people[0] to "LAB-1")).andExpect { status { isForbidden() } }
        }

        private fun staffOf(
            tenant: TestTenant,
            role: StandardRole,
        ): RequestPostProcessor = signIn.asStaff(tenant, tenants.addStaff(tenant, role))

        private fun import(
            staff: RequestPostProcessor,
            csv: String,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post("/api/v1/identity/patient-imports") {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content = JSON.writeValueAsString(mapOf("csv" to csv))
            }

        private fun lookUp(
            staff: RequestPostProcessor,
            reference: String,
        ): ResultActionsDsl =
            mvc.post("/api/v1/identity/patient-lookups") {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = JSON.writeValueAsString(mapOf("labReference" to reference))
            }

        /** A patient list as an LIS exports it, with each person's lab reference. */
        private fun csv(vararg rows: Pair<SyntheticPerson, String>): String =
            "lab_reference,full_name,sex,age_years,mobile\n" +
                rows.joinToString("") { (person, reference) ->
                    "$reference,${person.latinName.full},${person.sex.name.take(1)},${person.ageYears},${person.mobile}\n"
                }

        /** The lab's patients' lab references and numbers, in number order. */
        private fun TestTenant.patients(): List<Pair<String, String>> =
            asSystem {
                checkNotNull(
                    transactions.execute {
                        dsl
                            .select(PATIENT.LAB_REFERENCE, PATIENT.PATIENT_NUMBER)
                            .from(PATIENT)
                            .orderBy(PATIENT.PATIENT_NUMBER)
                            .fetch { it.value1() to it.value2() }
                    },
                )
            }

        private fun TestTenant.auditDetails(action: String): List<String> =
            asSystem {
                checkNotNull(
                    transactions.execute {
                        dsl.select(AUDIT_EVENT.DETAIL).from(AUDIT_EVENT).where(AUDIT_EVENT.ACTION.eq(action)).fetch { it.value1().data() }
                    },
                )
            }

        private companion object {
            val JSON: JsonMapper = JsonMapper.builder().build()
        }
    }
