package com.labos.consent.internal.web

import com.labos.consent.events.RightsRequestClosed
import com.labos.consent.events.RightsRequestOpened
import com.labos.consent.internal.db.jooq.Tables.NOMINEE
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
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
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

/** Rights requests the desk records, and the lab admin checks, works and answers (ADR-033). */
@IntegrationTest
@RecordApplicationEvents
@Verifies("REQ-CONS-006")
internal class RightsRequestApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val scenes: ConsentScenes,
        private val tenants: TestTenants,
        private val messages: TestMessages,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        fun `each type of request runs end to end, from the desk to the answer the patient is sent`() {
            val scene = scenes.scene()

            TYPES.forEach { type ->
                val id =
                    open(scene, type, identity = document("aadhaar"))
                        .andExpect {
                            status { isCreated() }
                            header { string("Location", startsWith("$REQUESTS/")) }
                            jsonPath("$.type") { value(type) }
                            jsonPath("$.channel") { value("desk") }
                            jsonPath("$.status") { value("in_progress") }
                            jsonPath("$.timer") { value("on_time") }
                            jsonPath("$.patientInitials") { value("T. P.") }
                            jsonPath("$.identity.method") { value("document") }
                            jsonPath("$.identity.document") { value("aadhaar") }
                        }.id()
                val receipt = messages.sentTo(scene.mobile).first()
                receipt.template shouldBe "consent.rights-request"
                receipt.parameters.keys shouldContainExactlyInAnyOrder setOf("labName", "date", "due", "link")
                receipt.parameters.getValue("link") shouldStartWith "https://patient.example.invalid/p/"

                close(scene, id, "completed", "The lab has done what you asked.").andExpect {
                    status { isOk() }
                    jsonPath("$.status") { value("closed") }
                    jsonPath("$.closure.outcome") { value("completed") }
                    jsonPath("$.closure.response") { value("The lab has done what you asked.") }
                    jsonPath("$.timer") { doesNotExist() }
                }
                val answer = messages.sentTo(scene.mobile).first()
                answer.template shouldBe "consent.rights-answer"
                answer.parameters.getValue("date") shouldBe receipt.parameters.getValue("date")
            }

            val patient = PatientId(scene.patient)
            events.stream(RightsRequestOpened::class.java).filter { it.patientId == patient }.map { it.type }.toList() shouldContainExactly
                TYPES
            events.stream(RightsRequestClosed::class.java).filter {
                it.patientId == patient
            }.map { it.outcome }.toList() shouldContainExactly
                TYPES.map { "completed" }
            scenes.audited(scene.lab).map { it.first }.filter { it.startsWith("consent.rights-request") } shouldContainExactly
                TYPES.flatMap { listOf("consent.rights-request.opened", "consent.rights-request.closed") }
            mvc.get("$PATIENTS/${scene.patient}/rights-requests") { with(scene.desk) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].type") { value(contains(*TYPES.reversed().toTypedArray())) }
                jsonPath("$.nominee.relationship") { value("spouse") }
            }
        }

        @Test
        fun `a request whose identity isn't checked can only be refused, until a code or a document checks it, once`() {
            val scene = scenes.scene()
            val id =
                open(scene, "erasure")
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.status") { value("received") }
                        jsonPath("$.identity") { doesNotExist() }
                    }.id()

            close(scene, id, "completed", "Done.").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("CONSENT_CLOSURE_INVALID") }
                jsonPath("$.errors[0].field") { value("outcome") }
                jsonPath("$.errors[0].code") { value("IdentityNotChecked") }
            }
            val (check, code) = scenes.deskCode(scene)
            checkIdentity(scene, id, code(check, wrong(code))).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("CONSENT_CODE_WRONG") }
            }
            checkIdentity(scene, id, code(check, code)).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("in_progress") }
                jsonPath("$.identity.method") { value("code") }
                jsonPath("$.identity.document") { doesNotExist() }
            }
            checkIdentity(scene, id, document("pan")).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_IDENTITY_CHECKED") }
            }

            // The code confirmed the request, so it confirms nothing else: not consent, not another request.
            mvc
                .post("$PATIENTS/${scene.patient}/captures") {
                    scenes.sendJson(
                        this,
                        scene.desk,
                        mapOf(
                            "noticeVersion" to 1,
                            "language" to "en",
                            "purposes" to emptyList<String>(),
                            "mobileCheckId" to check,
                            "code" to code,
                        ),
                    )
                }.andExpect { jsonPath("$.code") { value("CONSENT_CODE_USED") } }
            open(scene, "access", identity = code(check, code)).andExpect { jsonPath("$.code") { value("CONSENT_CODE_USED") } }

            val refused = open(scene, "grievance").id()
            close(scene, refused, "refused", "The lab could not confirm the request was yours.").andExpect {
                status { isOk() }
                jsonPath("$.closure.outcome") { value("refused") }
            }
            scenes.audited(scene.lab).map { it.first } shouldContainExactly
                listOf(
                    "consent.notice.published",
                    "consent.rights-request.opened",
                    "consent.mobile-check.sent",
                    "consent.rights-request.identity-checked",
                    "consent.rights-request.opened",
                    "consent.rights-request.closed",
                )
        }

        @Test
        fun `an erasure names each kind of record it kept from the retention schedule, and only an erasure keeps any`() {
            val scene = scenes.scene()
            mvc.get(RETENTION_REASONS) { with(scene.admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].key") { value(hasItem("reports")) }
                jsonPath("$.items[*].key") { value(not(hasItem("quality"))) }
                jsonPath("$.items[0].confirmed") { value(false) }
                jsonPath("$.items[0].record.hi") { exists() }
            }
            val erasure = open(scene, "erasure", identity = document("voter_id")).id()

            close(scene, erasure, "partly_completed", "Some records are kept.").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("kept") }
                jsonPath("$.errors[0].code") { value("Required") }
            }
            close(scene, erasure, "partly_completed", "Some records are kept.", kept = listOf("reports", "quality", "reports")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[*].field") { value(contains("kept[1]", "kept[2]")) }
                jsonPath("$.errors[*].code") { value(contains("Unknown", "Duplicate")) }
            }
            close(scene, erasure, "partly_completed", "Your other data is erased.", kept = listOf("reports", "requisitions")).andExpect {
                status { isOk() }
                jsonPath("$.closure.kept") { value(contains("reports", "requisitions")) }
            }
            close(scene, erasure, "refused", "Again.").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_RIGHTS_REQUEST_CLOSED") }
            }

            val access = open(scene, "access", identity = document("passport")).id()
            close(scene, access, "completed", "Sent.", kept = listOf("reports")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("kept") }
                jsonPath("$.errors[0].code") { value("NotAllowed") }
            }
        }

        @Test
        fun `a request is checked before it is recorded`() {
            val scene = scenes.scene()

            open(scene, "erasure", nominee = nominee()).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("CONSENT_RIGHTS_REQUEST_INVALID") }
                jsonPath("$.errors[0].field") { value("nominee") }
                jsonPath("$.errors[0].code") { value("NotAllowed") }
            }
            open(scene, "nomination", nominee = null).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("nominee") }
                jsonPath("$.errors[0].code") { value("Required") }
            }
            open(scene, "correction", details = "   ", language = "fr").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[*].field") { value(contains("details", "language")) }
                jsonPath("$.errors[*].code") { value(contains("Required", "Unknown")) }
            }
            open(scene, "access", identity = mapOf("method" to "document")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("identity.document") }
            }
            open(scene, "access", channel = "web").andExpect { status { isBadRequest() } }
            open(scene, "nomination", nominee = nominee(mobile = "12345")).andExpect { status { isBadRequest() } }
            open(scene, "access", details = "x".repeat(MAX_TEXT + 1)).andExpect { status { isBadRequest() } }
            requests(scene) shouldBe 0
        }

        @Test
        fun `a completed nomination replaces the patient's nominee, and a refused one names nobody`() {
            val scene = scenes.scene()
            val first = nominee(relationship = "parent")
            val second = nominee(relationship = "child")

            close(scene, open(scene, "nomination", identity = document("aadhaar"), nominee = first).id(), "completed", "Recorded.")
            close(scene, open(scene, "nomination", identity = document("aadhaar"), nominee = second).id(), "refused", "Not recorded.")
            mvc.get("$PATIENTS/${scene.patient}/rights-requests") { with(scene.desk) }.andExpect {
                jsonPath("$.nominee.relationship") { value("parent") }
            }
            close(scene, open(scene, "nomination", identity = document("aadhaar"), nominee = second).id(), "completed", "Recorded.")
            mvc.get("$PATIENTS/${scene.patient}/rights-requests") { with(scene.desk) }.andExpect {
                jsonPath("$.nominee.relationship") { value("child") }
                jsonPath("$.nominee.mobile") { value(second.getValue("mobile")) }
            }
            nominees(scene) shouldContainExactly listOf("parent" to true, "child" to false)
        }

        @Test
        fun `the desk records requests, only the lab admin works them, and no lab sees another's`() {
            val scene = scenes.scene()

            open(scene, "access", staff = scenes.staff(scene.lab, StandardRole.TECHNOLOGIST)).andExpect { status { isForbidden() } }
            open(scene, "access", staff = scenes.staff(scene.lab, StandardRole.PHLEBOTOMIST)).andExpect { status { isCreated() } }
            val id = open(scene, "grievance").andExpect { status { isCreated() } }.id()

            mvc.get(REQUESTS) { with(scene.desk) }.andExpect { status { isForbidden() } }
            mvc.get("$REQUESTS/$id") { with(scene.desk) }.andExpect { status { isForbidden() } }
            close(scene, id, "refused", "No.", staff = scene.desk).andExpect { status { isForbidden() } }
            mvc.get(REQUESTS) { with(scene.admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].id") { value(hasItem(id.toString())) }
            }

            val otherAdmin = scenes.staff(tenants.create(), StandardRole.LAB_ADMIN)
            mvc.get("$REQUESTS/$id") { with(otherAdmin) }.andExpect { status { isNotFound() } }
            mvc.get(REQUESTS) { with(otherAdmin) }.andExpect { jsonPath("$.items") { isEmpty() } }
            close(scene, id, "refused", "No.", staff = otherAdmin).andExpect { status { isNotFound() } }
            open(scene, "access", patient = UUID.randomUUID()).andExpect { status { isNotFound() } }
        }

        @Test
        fun `a retried request records once, and a patient with no number on record is recorded but not written to`() {
            val scene = scenes.scene()
            val key = UUID.randomUUID()

            val first = open(scene, "access", key = key).andExpect { status { isCreated() } }.id()
            open(scene, "access", key = key).andExpect { jsonPath("$.id") { value(first.toString()) } }
            requests(scene) shouldBe 1
            messages.sentTo(scene.mobile).count { it.template == "consent.rights-request" } shouldBe 1

            val unreachable = scenes.register(scene.desk, mobile = null)
            open(scene, "grievance", patient = unreachable, identity = document("other")).andExpect { status { isCreated() } }
        }

        @Test
        fun `requests and nominees are never rewritten, and a closed request never changes`() {
            val scene = scenes.scene()
            val id = open(scene, "nomination", identity = document("aadhaar"), nominee = nominee()).id()
            close(scene, id, "completed", "Recorded.")

            listOf(
                "update consent.rights_request set details = 'changed'",
                "update consent.nominee set name = 'Someone Else'",
            ).forEach { sql ->
                shouldThrow<SQLException> { TestDatabase.appConnection().use { it.createStatement().use { s -> s.executeUpdate(sql) } } }
                    .sqlState shouldBe INSUFFICIENT_PRIVILEGE
            }
            shouldThrow<SQLException> {
                TestDatabase.executeAsOwner("update consent.rights_request set response = 'changed' where id = '$id'")
            }.sqlState shouldBe CHECK_VIOLATION
        }

        private fun open(
            scene: ConsentScene,
            type: String,
            identity: Map<String, Any>? = null,
            nominee: Map<String, String>? = if (type == "nomination") nominee() else null,
            details: String = "Please act on my data.",
            channel: String = "desk",
            language: String = "en",
            staff: RequestPostProcessor = scene.desk,
            patient: UUID = scene.patient,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl {
            val body =
                buildMap {
                    put("type", type)
                    put("channel", channel)
                    put("language", language)
                    put("details", details)
                    nominee?.let { put("nominee", it) }
                    identity?.let { put("identity", it) }
                }
            return mvc.post("$PATIENTS/$patient/rights-requests") { scenes.sendJson(this, staff, body, key) }
        }

        private fun close(
            scene: ConsentScene,
            id: UUID,
            outcome: String,
            response: String,
            kept: List<String> = emptyList(),
            staff: RequestPostProcessor = scene.admin,
        ): ResultActionsDsl =
            mvc.post("$REQUESTS/$id/closure") {
                scenes.sendJson(this, staff, mapOf("outcome" to outcome, "response" to response, "kept" to kept))
            }

        private fun checkIdentity(
            scene: ConsentScene,
            id: UUID,
            proof: Map<String, Any>,
        ): ResultActionsDsl = mvc.post("$REQUESTS/$id/identity-check") { scenes.sendJson(this, scene.admin, proof) }

        private fun document(kind: String): Map<String, Any> = mapOf("method" to "document", "document" to kind)

        private fun code(
            check: UUID,
            code: String,
        ): Map<String, Any> = mapOf("method" to "code", "mobileCheckId" to check, "code" to code)

        private fun wrong(code: String): String = if (code == "111111") "222222" else "111111"

        private fun nominee(
            relationship: String = "spouse",
            mobile: String = scenes.nextPerson().mobile,
        ): Map<String, String> = mapOf("name" to "Test Nominee", "relationship" to relationship, "mobile" to mobile)

        private fun requests(scene: ConsentScene): Int =
            checkNotNull(
                scene.lab.asSystem {
                    transactions.execute {
                        dsl.fetchCount(dsl.selectFrom("consent.rights_request").where("patient_id = ?", scene.patient))
                    }
                },
            )

        /** [scene]'s patient's nominees, oldest first: each one's relationship, and whether a later one replaced them. */
        private fun nominees(scene: ConsentScene): List<Pair<String, Boolean>> =
            checkNotNull(
                scene.lab.asSystem {
                    transactions.execute {
                        dsl
                            .selectFrom(NOMINEE)
                            .where(NOMINEE.PATIENT_ID.eq(scene.patient))
                            .orderBy(NOMINEE.NAMED_AT)
                            .fetch { it.relationship to (it.replacedAt != null) }
                    }
                },
            )

        private companion object {
            const val REQUESTS = "/api/v1/consent/rights-requests"
            const val RETENTION_REASONS = "/api/v1/consent/retention-reasons"
            const val INSUFFICIENT_PRIVILEGE = "42501"
            const val CHECK_VIOLATION = "23514"
            const val MAX_TEXT = 2000
            val TYPES = listOf("access", "correction", "erasure", "nomination", "grievance")
        }
    }
