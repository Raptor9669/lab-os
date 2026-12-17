package com.labos.platform.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.platform.internal.db.jooq.Tables.SHARED_DEVICE
import com.labos.platform.internal.security.SharedDeviceCookies
import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestStaffMember
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import jakarta.servlet.http.Cookie
import org.hamcrest.Matchers.startsWith
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Shared PCs, and switching back on them with a PIN (ADR-060, guide §8.3). */
@IntegrationTest
@Verifies("REQ-SEC-009")
internal class SharedDeviceApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        fun `the lab admin enrols the PC they are at, which keeps only a hash of its HttpOnly cookie`() {
            val lab = tenants.create()
            val admin = signIn.asAdmin(lab)
            val key = UUID.randomUUID()
            val desk = signedIn(lab, tenants.addStaff(lab, StandardRole.FRONT_DESK))
            mvc.post(DEVICES) { enrolment(desk, lab, key) }.andExpect { status { isForbidden() } }

            val enrolled = enrol(admin, lab, key)
            val cookie = enrolled.response.getHeader(HttpHeaders.SET_COOKIE).orEmpty()
            cookie shouldStartWith "${SharedDeviceCookies.NAME}="
            listOf("HttpOnly", "SameSite=Strict", "Path=${SharedDeviceCookies.PATH}", "Max-Age=34560000").forEach {
                cookie shouldContain it
            }
            val token = enrolled.response.getCookie(SharedDeviceCookies.NAME)!!.value
            storedHashes(lab) shouldContainExactly listOf(sha256(token))
            JsonPath.read<String>(enrolled.response.contentAsString, "$.name") shouldBe "Front desk PC 1"

            // A retry can't carry the first cookie back, so the same PC gets a fresh one, and the first opens nothing.
            val retried = enrol(admin, lab, key)
            retried.response.getHeader("Idempotent-Replayed") shouldBe "true"
            val fresh = retried.response.getCookie(SharedDeviceCookies.NAME)!!.value
            storedHashes(lab) shouldContainExactly listOf(sha256(fresh))
            thisDevice(token).andExpect { status { isUnauthorized() } }
            thisDevice(fresh).andExpect {
                status { isOk() }
                jsonPath("$.name") { value("Front desk PC 1") }
                jsonPath("$.shifts.length()") { value(0) }
            }
            mvc.get(DEVICES) { with(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items.length()") { value(1) }
                jsonPath("$.items[0].openShifts") { value(0) }
            }
            audited(lab) shouldContainExactly listOf("platform.device.enrolled", "platform.device.reissued")
        }

        @Test
        fun `after a full sign-in a person sets a PIN, and the PIN alone switches back to them, as themselves`() {
            val lab = tenants.create()
            val token = enrolled(lab)
            val desk = tenants.addStaff(lab, StandardRole.FRONT_DESK)
            val deskSignIn = signedIn(lab, desk)

            listOf(
                "12345" to "Format",
                "12a456" to "Format",
                "123456" to "Weak",
                "777777" to "Weak",
                "654321" to "Weak",
            ).forEach { (pin, reason) ->
                setPin(deskSignIn, token, pin).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("PLATFORM_PIN_INVALID") }
                    jsonPath("$.errors[0].code") { value(reason) }
                }
            }
            setPin(deskSignIn, token, PIN).andExpect {
                status { isOk() }
                jsonPath("$.fromThisSignIn") { value(true) }
            }
            val shiftId = shiftOf(token)
            thisDevice(token).andExpect {
                jsonPath("$.shifts[0].displayName") { value(startsWith("Staff ")) }
                jsonPath("$.shifts[0].triesLeft") { value(5) }
                jsonPath("$.yourShift") { doesNotExist() }
            }

            val unlocked = unlock(token, shiftId, PIN).andExpect { status { isOk() } }.andReturn()
            JsonPath.read<String>(unlocked.response.contentAsString, "$.current.userId") shouldBe desk.userId.value.toString()
            // The new session is in the database, like any other: its cookie alone carries it.
            val session =
                Cookie(SESSION_COOKIE, checkNotNull(unlocked.response.getCookie(SESSION_COOKIE)) { "No session was started" }.value)
            mvc.get("/api/v1/platform/session") { cookie(session) }.andExpect {
                status { isOk() }
                jsonPath("$.current.userId") { value(desk.userId.value.toString()) }
            }
            // A PIN session works as the person, and can't set a PIN itself.
            mvc.put(SHIFT) {
                cookie(session, Cookie(SharedDeviceCookies.NAME, token))
                pin(PIN)
            }.andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_PIN_NEEDS_FULL_SIGN_IN") }
            }
            mvc.get(DEVICE) { cookie(session, Cookie(SharedDeviceCookies.NAME, token)) }.andExpect {
                jsonPath("$.pinSession") { value(true) }
                jsonPath("$.yourShift.fromThisSignIn") { value(false) }
            }
            actors(lab, "platform.shift.unlocked") shouldContainExactly listOf("user" to desk.userId.value)
        }

        @Test
        fun `five wrong PINs lock it however they arrive, until a full sign-in sets one again`() {
            val lab = tenants.create()
            val token = enrolled(lab)
            val desk = tenants.addStaff(lab, StandardRole.FRONT_DESK)
            setPin(signedIn(lab, desk), token, PIN).andExpect { status { isOk() } }
            val shiftId = shiftOf(token)

            unlock(token, shiftId, WRONG).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PLATFORM_PIN_WRONG") }
            }
            thisDevice(token).andExpect { jsonPath("$.shifts[0].triesLeft") { value(4) } }
            val pool = Executors.newFixedThreadPool(TRIES_AT_ONCE)
            val statuses =
                pool.use { threads ->
                    threads
                        .invokeAll(List(TRIES_AT_ONCE) { Callable { unlock(token, shiftId, WRONG).andReturn().response.status } })
                        .map { it.get() }
                }
            statuses.count { it == BAD_REQUEST } shouldBe 3
            statuses.count { it == UNPROCESSABLE } shouldBe TRIES_AT_ONCE - 3
            unlock(token, shiftId, PIN).andExpect { jsonPath("$.code") { value("PLATFORM_PIN_LOCKED") } }
            thisDevice(token).andExpect { jsonPath("$.shifts[0].triesLeft") { value(0) } }
            actors(lab, "platform.shift.refused").size shouldBe 4
            actors(lab, "platform.shift.locked").single().first shouldBe "device"

            setPin(signedIn(lab, desk), token, OTHER_PIN).andExpect { status { isOk() } }
            unlock(token, shiftOf(token), OTHER_PIN).andExpect { status { isOk() } }
        }

        @Test
        fun `an ended shift, a deactivated person, another lab and a retired PC unlock nothing`() {
            val lab = tenants.create()
            val token = enrolled(lab)
            val desk = tenants.addStaff(lab, StandardRole.FRONT_DESK)
            val deskSignIn = signedIn(lab, desk)
            setPin(deskSignIn, token, PIN)
            mvc.delete(SHIFT) {
                with(deskSignIn)
                with(csrfToken())
                cookie(Cookie(SharedDeviceCookies.NAME, token))
            }.andExpect { status { isNoContent() } }
            thisDevice(token).andExpect { jsonPath("$.shifts.length()") { value(0) } }

            setPin(deskSignIn, token, PIN)
            val shiftId = shiftOf(token)
            deactivate(lab, desk)
            unlock(token, shiftId, PIN).andExpect { status { isNotFound() } }

            val other = tenants.create()
            setPin(signIn.asAdmin(other), token, PIN).andExpect {
                status { isUnauthorized() }
                jsonPath("$.code") { value("PLATFORM_DEVICE_NOT_ENROLLED") }
            }

            val deviceId = JsonPath.read<String>(thisDevice(token).andReturn().response.contentAsString, "$.id")
            mvc.post("$DEVICES/$deviceId/retire") {
                with(signIn.asAdmin(lab))
                with(csrfToken())
            }.andExpect {
                status { isOk() }
                jsonPath("$.retiredAt") { exists() }
            }
            thisDevice(token).andExpect { status { isUnauthorized() } }
            unlock(token, shiftId, PIN).andExpect { status { isUnauthorized() } }
            mvc.get(DEVICE).andExpect { status { isUnauthorized() } }
        }

        private fun enrol(
            admin: RequestPostProcessor,
            lab: TestTenant,
            key: UUID = UUID.randomUUID(),
        ) = mvc.post(DEVICES) { enrolment(admin, lab, key) }.andExpect { status { isCreated() } }.andReturn()

        private fun enrolled(lab: TestTenant): String = enrol(signIn.asAdmin(lab), lab).response.getCookie(SharedDeviceCookies.NAME)!!.value

        private fun MockHttpServletRequestDsl.enrolment(
            signedIn: RequestPostProcessor,
            lab: TestTenant,
            key: UUID,
        ) {
            with(signedIn)
            with(csrfToken())
            header("Idempotency-Key", key.toString())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"  Front desk PC 1 ","siteId":"${lab.siteId.value}"}"""
        }

        private fun signedIn(
            lab: TestTenant,
            member: TestStaffMember,
        ): RequestPostProcessor = signIn.asStaff(lab, member)

        private fun setPin(
            signedIn: RequestPostProcessor,
            token: String,
            pin: String,
        ): ResultActionsDsl =
            mvc.put(SHIFT) {
                with(signedIn)
                cookie(Cookie(SharedDeviceCookies.NAME, token))
                pin(pin)
            }

        private fun MockHttpServletRequestDsl.pin(pin: String) {
            with(csrfToken())
            contentType = MediaType.APPLICATION_JSON
            content = """{"pin":"$pin"}"""
        }

        private fun thisDevice(token: String): ResultActionsDsl = mvc.get(DEVICE) { cookie(Cookie(SharedDeviceCookies.NAME, token)) }

        private fun shiftOf(token: String): String =
            JsonPath.read(thisDevice(token).andReturn().response.contentAsString, "$.shifts[0].shiftId")

        private fun unlock(
            token: String,
            shiftId: String,
            pin: String,
        ): ResultActionsDsl =
            mvc.post("$DEVICE/unlock") {
                with(csrfToken())
                cookie(Cookie(SharedDeviceCookies.NAME, token))
                contentType = MediaType.APPLICATION_JSON
                content = """{"shiftId":"$shiftId","pin":"$pin"}"""
            }

        private fun deactivate(
            lab: TestTenant,
            member: TestStaffMember,
        ) {
            val admin = signIn.asAdmin(lab)
            val path = "/api/v1/platform/staff/${member.userId.value}"
            val version = JsonPath.read<Int>(mvc.get(path) { with(admin) }.andReturn().response.contentAsString, "$.version")
            mvc.put("$path/status") {
                with(admin)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = """{"status":"deactivated"}"""
            }.andExpect { status { isOk() } }
        }

        private fun storedHashes(lab: TestTenant): List<String> =
            lab.asSystem {
                checkNotNull(
                    transactions.execute {
                        dsl.select(SHARED_DEVICE.TOKEN_HASH).from(SHARED_DEVICE).fetch(SHARED_DEVICE.TOKEN_HASH)
                    },
                )
            }

        private fun audited(lab: TestTenant): List<String> =
            lab.asSystem {
                checkNotNull(
                    transactions.execute {
                        dsl
                            .select(AUDIT_EVENT.ACTION)
                            .from(AUDIT_EVENT)
                            .where(AUDIT_EVENT.ACTION.startsWith("platform.device."))
                            .orderBy(AUDIT_EVENT.ID)
                            .fetch(AUDIT_EVENT.ACTION)
                    },
                )
            }

        /** Who each [action] was recorded as: the actor's type and ID. */
        private fun actors(
            lab: TestTenant,
            action: String,
        ): List<Pair<String, UUID?>> =
            lab.asSystem {
                checkNotNull(
                    transactions.execute {
                        dsl
                            .select(AUDIT_EVENT.ACTOR_TYPE, AUDIT_EVENT.ACTOR_ID)
                            .from(AUDIT_EVENT)
                            .where(AUDIT_EVENT.ACTION.eq(action))
                            .orderBy(AUDIT_EVENT.ID)
                            .fetch { it.value1() to it.value2() }
                    },
                )
            }

        private fun sha256(value: String): String =
            HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.toByteArray()),
            )

        private companion object {
            const val SESSION_COOKIE = "LABOS_SESSION"
            const val DEVICES = "/api/v1/platform/shared-devices"
            const val DEVICE = SharedDeviceCookies.PATH
            const val SHIFT = "$DEVICE/shift"
            const val PIN = "480317"
            const val OTHER_PIN = "905162"
            const val WRONG = "480318"
            const val TRIES_AT_ONCE = 8
            const val BAD_REQUEST = 400
            const val UNPROCESSABLE = 422
        }
    }
