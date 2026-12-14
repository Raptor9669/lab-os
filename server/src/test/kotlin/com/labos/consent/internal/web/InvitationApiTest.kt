package com.labos.consent.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.internal.db.jooq.Tables.INVITATION
import com.labos.consent.internal.web.ConsentScenes.Companion.PATIENTS
import com.labos.platform.PatientLinkToken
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
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.startsWith
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

@IntegrationTest
@Verifies("REQ-CONS-004")
internal class InvitationApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val scenes: ConsentScenes,
        private val tenants: TestTenants,
        private val messages: TestMessages,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        fun `a QR invitation shows its link and code once, for thirty minutes, and a retry never shows them again`() {
            val scene = scenes.scene()
            val key = UUID.randomUUID()

            val issued =
                invite(scene, mapOf("channel" to "qr"), key)
                    .andExpect {
                        status { isCreated() }
                        header { string("Location", startsWith("$PATIENTS/${scene.patient}/invitations/")) }
                        jsonPath("$.channel") { value("qr") }
                        jsonPath("$.status") { value("open") }
                        jsonPath("$.link") { value(startsWith("https://patient.example.invalid/c/")) }
                        jsonPath("$.qrCode") { value(startsWith("<svg")) }
                        jsonPath("$.sentTo") { doesNotExist() }
                    }.andReturn()
                    .response.contentAsString
            val id = UUID.fromString(JsonPath.read(issued, "$.id"))
            val issuedAt = OffsetDateTime.parse(JsonPath.read<String>(issued, "$.issuedAt"))
            OffsetDateTime.parse(JsonPath.read<String>(issued, "$.expiresAt")) shouldBe issuedAt + Duration.ofMinutes(30)

            invite(scene, mapOf("channel" to "qr"), key).andExpect {
                status { isCreated() }
                header { string("Idempotent-Replayed", "true") }
                jsonPath("$.id") { value(id.toString()) }
                jsonPath("$.link") { doesNotExist() }
                jsonPath("$.qrCode") { doesNotExist() }
            }
            mvc.get("$PATIENTS/${scene.patient}/invitations/$id") { with(scene.desk) }.andExpect {
                status { isOk() }
                jsonPath("$.status") { value("open") }
                jsonPath("$.link") { doesNotExist() }
            }

            // Only the token's hash is stored, so the database can't give the link back.
            val token = checkNotNull(PatientLinkToken.parse(JsonPath.read<String>(issued, "$.link").substringAfterLast('/')))
            storedHash(scene, id) shouldBe token.hash
            token.tenantId shouldBe scene.lab.tenantId
            scenes.audited(scene.lab).map { it.first }.count { it == "consent.invitation.issued" } shouldBe 1
        }

        @Test
        fun `a web invitation sends its link to a number on the record, in the patient's language, for seven days`() {
            val scene = scenes.scene()

            invite(scene, webInvitation(scene.mobile, "whatsapp", "hi")).andExpect {
                status { isCreated() }
                jsonPath("$.channel") { value("web") }
                jsonPath("$.link") { doesNotExist() }
                jsonPath("$.sentTo.mobileLastFour") { value(scene.mobile.takeLast(4)) }
                jsonPath("$.sentTo.relationship") { value("self") }
                jsonPath("$.sentTo.channel") { value("whatsapp") }
            }
            val sent = messages.sentTo(scene.mobile).first()
            sent.template shouldBe "consent.invitation"
            sent.language shouldBe "hi"
            sent.text shouldContain "Demo Diagnostics की गोपनीयता सूचना पढ़ें"
            sent.parameters.getValue("link") shouldStartWith "https://patient.example.invalid/c/"
            val (issuedAt, expiresAt) =
                checkNotNull(
                    scene.lab.asSystem {
                        transactions.execute { dsl.select(INVITATION.ISSUED_AT, INVITATION.EXPIRES_AT).from(INVITATION).fetchOne() }
                    },
                )
            Duration.between(issuedAt, expiresAt) shouldBe Duration.ofDays(7)
        }

        @Test
        fun `a web invitation needs a number on the record, a channel and a language the notice is in`() {
            val scene = scenes.scene()

            invite(scene, mapOf("channel" to "web")).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("CONSENT_INVITATION_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("mobile", "messageChannel", "language")) }
            }
            invite(scene, webInvitation(scene.mobile, "sms", "ta")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[*].field") { value(contains("language")) }
            }
            val stranger = scenes.nextPerson().mobile
            invite(scene, webInvitation(stranger, "sms", "en")).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_MOBILE_NOT_ON_RECORD") }
            }
            messages.sentTo(stranger).size shouldBe 0

            val withoutMobile = scenes.register(scene.desk, mobile = null)
            invite(scene.copy(patient = withoutMobile), mapOf("channel" to "qr")).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_NO_MOBILE_ON_RECORD") }
            }
        }

        @Test
        fun `a new invitation replaces the open one, and one past its time has expired`() {
            val scene = scenes.scene()
            val first = invite(scene, mapOf("channel" to "qr")).id()
            val second = invite(scene, webInvitation(scene.mobile, "sms", "en")).id()

            status(scene, first) shouldBe "replaced"
            status(scene, second) shouldBe "open"
            TestDatabase.executeAsOwner(
                "update consent.invitation set issued_at = issued_at - interval '8 days', " +
                    "expires_at = expires_at - interval '8 days' where id = '$second'",
            )
            status(scene, second) shouldBe "expired"
            invite(scene, mapOf("channel" to "qr")).andExpect { status { isCreated() } }
        }

        @Test
        fun `the desk invites, every member of staff follows, and no lab sees another's invitations`() {
            val scene = scenes.scene()
            val technologist = scenes.staff(scene.lab, StandardRole.TECHNOLOGIST)
            invite(scene, mapOf("channel" to "qr"), staff = technologist).andExpect { status { isForbidden() } }
            val id = invite(scene, mapOf("channel" to "qr")).id()

            mvc.get("$PATIENTS/${scene.patient}/invitations/$id") { with(technologist) }.andExpect { status { isOk() } }
            val otherDesk = scenes.staff(tenants.create(), StandardRole.FRONT_DESK)
            mvc.get("$PATIENTS/${scene.patient}/invitations/$id") { with(otherDesk) }.andExpect { status { isNotFound() } }
            invite(scene, mapOf("channel" to "qr"), staff = otherDesk).andExpect { status { isNotFound() } }
            val elsewhere = scenes.scene()
            mvc.get("$PATIENTS/${elsewhere.patient}/invitations/$id") { with(elsewhere.desk) }.andExpect { status { isNotFound() } }
        }

        @Test
        fun `an invitation is never rewritten, and closes once`() {
            val scene = scenes.scene()
            val first = invite(scene, mapOf("channel" to "qr")).id()
            invite(scene, mapOf("channel" to "qr")).id()

            shouldThrow<SQLException> {
                TestDatabase.appConnection().use {
                    it.createStatement().use { s -> s.executeUpdate("update consent.invitation set expires_at = now()") }
                }
            }.sqlState shouldBe INSUFFICIENT_PRIVILEGE
            shouldThrow<SQLException> {
                TestDatabase.executeAsOwner("update consent.invitation set closed_reason = 'answered' where id = '$first'")
            }.sqlState shouldBe CHECK_VIOLATION
            scenes.audited(scene.lab).map { it.first } shouldContainExactly
                listOf("consent.notice.published", "consent.invitation.issued", "consent.invitation.issued")
        }

        private fun invite(
            scene: ConsentScene,
            request: Map<String, Any>,
            key: UUID = UUID.randomUUID(),
            staff: RequestPostProcessor = scene.desk,
        ): ResultActionsDsl = mvc.post("$PATIENTS/${scene.patient}/invitations") { sendJson(staff, request, key) }

        private fun webInvitation(
            mobile: String,
            channel: String,
            language: String,
        ) = mapOf("channel" to "web", "mobile" to mobile, "messageChannel" to channel, "language" to language)

        private fun status(
            scene: ConsentScene,
            id: UUID,
        ): String =
            JsonPath.read(
                mvc
                    .get("$PATIENTS/${scene.patient}/invitations/$id") { with(scene.desk) }
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString,
                "$.status",
            )

        private fun storedHash(
            scene: ConsentScene,
            id: UUID,
        ): String =
            checkNotNull(
                scene.lab.asSystem {
                    transactions.execute {
                        dsl.select(INVITATION.TOKEN_HASH).from(INVITATION).where(INVITATION.ID.eq(id)).fetchOne(INVITATION.TOKEN_HASH)
                    }
                },
            )

        private fun MockHttpServletRequestDsl.sendJson(
            staff: RequestPostProcessor,
            body: Any,
            key: UUID,
        ) = scenes.sendJson(this, staff, body, key)

        private companion object {
            const val INSUFFICIENT_PRIVILEGE = "42501"
            const val CHECK_VIOLATION = "23514"
        }
    }
