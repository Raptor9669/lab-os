package com.labos.consent.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.Consents
import com.labos.consent.events.ConsentWithdrawn
import com.labos.consent.internal.db.jooq.Tables.CONSENT_RECORD
import com.labos.consent.internal.db.jooq.Tables.WITHDRAWAL
import com.labos.consent.internal.web.ConsentScenes.Companion.PATIENTS
import com.labos.identity.PatientId
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestMessages
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldStartWith
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.startsWith
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import java.util.UUID

/** Withdrawing consent at the desk, at the patient's request (ADR-032). */
@IntegrationTest
@RecordApplicationEvents
@Verifies("REQ-CONS-005")
internal class WithdrawalApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val scenes: ConsentScenes,
        private val tenants: TestTenants,
        private val messages: TestMessages,
        private val consents: Consents,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        fun `the desk withdraws what the patient asks, with no code, and the patient is sent a receipt with a link`() {
            val scene = scenes.scene()
            scenes.consent(scene, listOf("testing-and-reporting", "reminders"), language = "hi")
            val receipt = messages.sentTo(scene.mobile).first()
            receipt.template shouldBe "consent.receipt"
            receipt.parameters.getValue("link") shouldMatch Regex("""^https://patient\.example\.invalid/p/[A-Za-z0-9_-]{43}$""")

            val withdrawal =
                withdraw(scene, listOf("reminders"))
                    .andExpect {
                        status { isCreated() }
                        header { string("Location", startsWith("$PATIENTS/${scene.patient}/withdrawals/")) }
                        jsonPath("$.channel") { value("desk") }
                        jsonPath("$.purposes") { value(contains("reminders")) }
                    }.id()

            mvc.get("$PATIENTS/${scene.patient}") { with(scenes.staff(scene.lab, StandardRole.TECHNOLOGIST)) }.andExpect {
                jsonPath("$.purposes[*].purpose") { value(contains(*ConsentScenes.PURPOSES)) }
                jsonPath("$.purposes[*].status") {
                    value(contains("given", "declined", "withdrawn", "declined", "declined", "declined", "declined"))
                }
                jsonPath("$.purposes[2].noticeVersion") { value(1) }
            }
            mvc.get("$PATIENTS/${scene.patient}/withdrawals/$withdrawal") { with(scene.desk) }.andExpect {
                status { isOk() }
                jsonPath("$.purposes") { value(contains("reminders")) }
            }
            scene.has("reminders") shouldBe false
            scene.has("testing-and-reporting") shouldBe true
            withdrawnBy(scene) shouldContainExactly listOf(WithdrawnBy(withdrawal, "desk", staff = true, link = false))
            events
                .stream(ConsentWithdrawn::class.java)
                .filter { it.patientId == PatientId(scene.patient) }
                .map { Triple(it.captureId, it.withdrawalId, it.purposes) }
                .toList() shouldContainExactly listOf(Triple(null, withdrawal, listOf("reminders")))

            val sent = messages.sentTo(scene.mobile).first()
            sent.template shouldBe "consent.withdrawal"
            sent.language shouldBe "hi"
            sent.parameters.getValue("link") shouldStartWith "https://patient.example.invalid/p/"
            sent.parameters.getValue("link") shouldNotBe receipt.parameters.getValue("link")
            scenes.audited(scene.lab).map { it.first } shouldContainExactly
                listOf("consent.notice.published", "consent.mobile-check.sent", "consent.capture.recorded", "consent.withdrawal.recorded")
        }

        @Test
        @Verifies("REQ-CONS-012")
        fun `a withdrawal on one of a person's merged records ends the consent their other record gave before it`() {
            val kept = scenes.scene()
            val mobile = scenes.nextPerson().mobile
            val duplicate = kept.copy(patient = scenes.register(kept.desk, mobile), mobile = mobile)
            scenes.consent(kept, listOf("testing-and-reporting", "reminders"))
            scenes.consent(duplicate, listOf("testing-and-reporting", "reminders"))
            withdraw(duplicate, listOf("reminders")).andExpect { status { isCreated() } }
            // Two records, not yet known to be one person's.
            kept.has("reminders") shouldBe true

            val merge = mapOf("keptPatientId" to kept.patient, "mergedPatientId" to duplicate.patient, "reason" to "Same person")
            mvc.post("/api/v1/identity/patient-merges") { scenes.sendJson(this, kept.admin, merge, UUID.randomUUID()) }.andExpect {
                status { isCreated() }
            }

            kept.has("reminders") shouldBe false
            kept.has("testing-and-reporting") shouldBe true
            // The desk sees it on the record kept, as nothing is sent on the consent there.
            standing(kept, "reminders") shouldBe ("withdrawn" to true)
            standing(kept, "testing-and-reporting") shouldBe ("given" to false)
            standing(duplicate, "reminders") shouldBe ("withdrawn" to false)
            // Asked again on the record kept, the person consents after their withdrawal: that holds.
            scenes.consent(kept, listOf("testing-and-reporting", "reminders"))
            kept.has("reminders") shouldBe true
            standing(kept, "reminders") shouldBe ("given" to false)
        }

        /** How the desk sees [purpose] on [scene]'s record, and whether for a withdrawal on another of the person's. */
        private fun standing(
            scene: ConsentScene,
            purpose: String,
        ): Pair<String, Boolean> {
            val body = mvc.get("/api/v1/consent/patients/${scene.patient}") { with(scene.desk) }.andReturn().response.contentAsString
            val found = JsonPath.read<List<Map<String, Any>>>(body, "$.purposes[?(@.purpose == '$purpose')]").single()
            return found.getValue("status") as String to found.getValue("onOtherRecord") as Boolean
        }

        @Test
        fun `only purposes the patient consents to now are withdrawn, each once`() {
            val scene = scenes.scene()
            scenes.consent(scene, listOf("testing-and-reporting"))

            withdraw(scene, listOf("testing-and-reporting", "reminders", "testing-and-reporting")).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("CONSENT_WITHDRAWAL_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("purposes[1]", "purposes[2]")) }
                jsonPath("$.errors[*].code") { value(contains("NotGiven", "Duplicate")) }
            }
            withdraw(scene, emptyList()).andExpect { status { isBadRequest() } }
            withdraw(scene, listOf("Not A Purpose")).andExpect { status { isBadRequest() } }
            scene.has("testing-and-reporting") shouldBe true
            withdrawnBy(scene) shouldBe emptyList()

            withdraw(scene, listOf("testing-and-reporting")).andExpect { status { isCreated() } }
            withdraw(scene, listOf("testing-and-reporting")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].code") { value("NotGiven") }
            }
        }

        @Test
        fun `a retried withdrawal records once`() {
            val scene = scenes.scene()
            scenes.consent(scene, listOf("reminders"))
            val key = UUID.randomUUID()

            val first = withdraw(scene, listOf("reminders"), key = key).andExpect { status { isCreated() } }.id()
            withdraw(scene, listOf("reminders"), key = key).andExpect {
                status { isCreated() }
                jsonPath("$.id") { value(first.toString()) }
            }
            withdrawnBy(scene).map { it.id } shouldContainExactly listOf(first)
            messages.sentTo(scene.mobile).count { it.template == "consent.withdrawal" } shouldBe 1
        }

        @Test
        fun `no receipt goes when the confirming number has left the record`() {
            val scene = scenes.scene()
            scenes.consent(scene, listOf("reminders"))
            // The record's number changes; identity has no API for it yet.
            val newNumber = scenes.nextPerson().mobile
            TestDatabase.executeAsOwner("update identity.patient_contact set mobile = '$newNumber' where patient_id = '${scene.patient}'")

            withdraw(scene, listOf("reminders")).andExpect { status { isCreated() } }
            messages.sentTo(scene.mobile).none { it.template == "consent.withdrawal" } shouldBe true
        }

        @Test
        fun `staff who take consent withdraw it, every member of staff sees it, and no lab another's`() {
            val scene = scenes.scene()
            scenes.consent(scene, listOf("testing-and-reporting", "reminders"))

            withdraw(scene, listOf("reminders"), staff = scenes.staff(scene.lab, StandardRole.TECHNOLOGIST)).andExpect {
                status { isForbidden() }
            }
            val withdrawal =
                withdraw(scene, listOf("reminders"), staff = scenes.staff(scene.lab, StandardRole.PHLEBOTOMIST))
                    .andExpect { status { isCreated() } }
                    .id()

            val otherDesk = scenes.staff(tenants.create(), StandardRole.FRONT_DESK)
            withdraw(scene, listOf("testing-and-reporting"), staff = otherDesk).andExpect { status { isNotFound() } }
            mvc.get("$PATIENTS/${scene.patient}/withdrawals/$withdrawal") { with(otherDesk) }.andExpect { status { isNotFound() } }
            val stranger = scenes.register(scene.desk, scenes.nextPerson().mobile)
            mvc.get("$PATIENTS/$stranger/withdrawals/$withdrawal") { with(scene.desk) }.andExpect { status { isNotFound() } }
            withdraw(scene, listOf("reminders"), patient = UUID.randomUUID()).andExpect { status { isNotFound() } }
        }

        @Test
        fun `withdrawals and privacy links are never rewritten, and a record ends by a capture or a withdrawal`() {
            val scene = scenes.scene()
            scenes.consent(scene, listOf("reminders"))
            withdraw(scene, listOf("reminders")).andExpect { status { isCreated() } }

            listOf(
                "update consent.withdrawal set channel = 'web'",
                "update consent.privacy_link set expires_at = expires_at + interval '1 year'",
            ).forEach { sql ->
                shouldThrow<SQLException> { TestDatabase.appConnection().use { it.createStatement().use { s -> s.executeUpdate(sql) } } }
                    .sqlState shouldBe INSUFFICIENT_PRIVILEGE
            }
            shouldThrow<SQLException> {
                TestDatabase.executeAsOwner(
                    "insert into consent.withdrawal (id, tenant_id, patient_id, channel, withdrawn_at, retention_class) " +
                        "values (gen_random_uuid(), '${scene.lab.tenantId}', '${scene.patient}', 'desk', now(), 'consent.withdrawal')",
                )
            }.sqlState shouldBe CHECK_VIOLATION
        }

        private fun ConsentScene.has(purpose: String): Boolean = lab.asSystem { consents.has(PatientId(patient), purpose) }

        private fun withdraw(
            scene: ConsentScene,
            purposes: List<String>,
            key: UUID = UUID.randomUUID(),
            staff: RequestPostProcessor = scene.desk,
            patient: UUID = scene.patient,
        ): ResultActionsDsl =
            mvc.post("$PATIENTS/$patient/withdrawals") { scenes.sendJson(this, staff, mapOf("purposes" to purposes), key) }

        private data class WithdrawnBy(
            val id: UUID,
            val channel: String,
            val staff: Boolean,
            val link: Boolean,
        )

        /** [scene]'s patient's withdrawals, each with who made it, once each record it ended is checked to cite it. */
        private fun withdrawnBy(scene: ConsentScene): List<WithdrawnBy> =
            checkNotNull(
                scene.lab.asSystem {
                    transactions.execute {
                        val withdrawals =
                            dsl
                                .selectFrom(WITHDRAWAL)
                                .where(WITHDRAWAL.PATIENT_ID.eq(scene.patient))
                                .orderBy(WITHDRAWAL.WITHDRAWN_AT)
                                .fetch { WithdrawnBy(it.id, it.channel, it.withdrawnBy != null, it.privacyLinkId != null) }
                        withdrawals.forEach { withdrawal ->
                            dsl.fetchCount(
                                CONSENT_RECORD,
                                CONSENT_RECORD.ENDED_BY_WITHDRAWAL_ID.eq(withdrawal.id),
                                CONSENT_RECORD.ENDED_REASON.eq("withdrawn"),
                                CONSENT_RECORD.ENDED_BY_CAPTURE_ID.isNull,
                            ) shouldBe 1
                        }
                        withdrawals
                    }
                },
            )

        private companion object {
            const val INSUFFICIENT_PRIVILEGE = "42501"
            const val CHECK_VIOLATION = "23514"
        }
    }
