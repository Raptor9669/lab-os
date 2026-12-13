package com.labos.platform.internal.logging

import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestTenants
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import com.labos.testkit.synthetic.Canaries
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import java.util.UUID

/**
 * Sends the canary values through the paths most likely to log what a request carried: rejected
 * input, unreadable JSON, a refused business rule, a write that is audited, and an endpoint the
 * caller may not use. The log-canary extension from libs/testkit fails this test, like any other,
 * if a canary value reaches a log (guide §8.6).
 */
@IntegrationTest
@Verifies("REQ-SEC-001")
class LogCanaryTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
    ) {
        private val tenant by lazy { tenants.create() }
        private val frontDesk by lazy { signIn.asStaff(tenant, tenants.addStaff(tenant, StandardRole.FRONT_DESK)) }
        private val name = Canaries.MOTHER.latin.full

        @Test
        fun `rejected and unreadable input is not logged`() {
            post("/api/v1/probe/inputs", """{"name": " ", "code": "${Canaries.MOBILE}${Canaries.EMAIL}"}""")
                .andExpect { status { isBadRequest() } }
            post("/api/v1/probe/inputs", """{"name": "$name", "code": ${Canaries.MOBILE}""")
                .andExpect { status { isBadRequest() } }
            post("/api/v1/probe/inputs", """{"name": ["${Canaries.MOTHER.devanagari.full}"]}""")
                .andExpect { status { isBadRequest() } }
        }

        @Test
        fun `audited and refused writes are not logged`() {
            post("/api/v1/probe/records", """{"name": "$name"}""", idempotencyKey = UUID.randomUUID())
                .andExpect { status { isCreated() } }
            post("/api/v1/probe/records", """{"name": "${Canaries.SON.devanagari.full}"}""")
                .andExpect { status { isBadRequest() } }
        }

        @Test
        fun `requests the caller may not make are not logged`() {
            post("/api/v1/probe/records/${UUID.randomUUID()}/validation", """{"name": "$name"}""")
                .andExpect { status { isForbidden() } }
        }

        private fun post(
            path: String,
            json: String,
            idempotencyKey: UUID? = null,
        ) = mvc.post(path) {
            with(frontDesk)
            with(csrfToken())
            idempotencyKey?.let { header("Idempotency-Key", it.toString()) }
            contentType = MediaType.APPLICATION_JSON
            content = json
        }
    }
