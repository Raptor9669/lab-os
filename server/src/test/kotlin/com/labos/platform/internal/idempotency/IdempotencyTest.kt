package com.labos.platform.internal.idempotency

import com.labos.platform.StandardRole
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.platform.internal.db.jooq.Tables.IDEMPOTENCY_KEY
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestSignIn
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

@IntegrationTest
@Verifies("REQ-PLAT-007")
internal class IdempotencyTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
        private val cleanup: IdempotencyKeyCleanup,
        private val dsl: org.jooq.DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        private val tenant by lazy { tenants.create() }
        private val frontDesk by lazy { frontDeskOf(tenant) }

        @Test
        fun `a retry with the same key and body gets the first response, and the work happens once`() {
            val key = UUID.randomUUID()

            val first =
                create(key, "Sample")
                    .andExpect {
                        status { isCreated() }
                        header { doesNotExist("Idempotent-Replayed") }
                    }.andReturn()
                    .response
            val retry =
                create(key, "Sample")
                    .andExpect {
                        status { isCreated() }
                        header { string("Idempotent-Replayed", "true") }
                    }.andReturn()
                    .response

            retry.contentAsString shouldBe first.contentAsString
            retry.getHeader("Location") shouldBe first.getHeader("Location")
            tenant.createdCount() shouldBe 1
        }

        @Test
        fun `reusing a key for a different request is refused`() {
            val key = UUID.randomUUID()
            create(key, "Sample").andExpect { status { isCreated() } }

            create(key, "Another sample").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_IDEMPOTENCY_KEY_REUSED") }
            }
            tenant.createdCount() shouldBe 1
        }

        @Test
        fun `keys belong to one tenant`() {
            val key = UUID.randomUUID()
            val otherTenant = tenants.create()

            create(key, "Sample").andExpect { status { isCreated() } }
            create(key, "Sample", frontDeskOf(otherTenant)).andExpect {
                status { isCreated() }
                header { doesNotExist("Idempotent-Replayed") }
            }
        }

        @Test
        fun `a retry while the first request is still running is refused at once`() {
            val key = UUID.randomUUID()
            TestDatabase.ownerConnection().use { connection ->
                val lock = "hashtextextended('idempotency:${tenant.tenantId}:$key', 0)"
                connection.createStatement().use { it.execute("select pg_advisory_lock($lock)") }

                create(key, "Sample").andExpect {
                    status { isConflict() }
                    jsonPath("$.code") { value("PLATFORM_IDEMPOTENCY_KEY_IN_PROGRESS") }
                }
                connection.createStatement().use { it.execute("select pg_advisory_unlock($lock)") }
            }
            create(key, "Sample").andExpect { status { isCreated() } }
        }

        @Test
        fun `a failed request stores nothing, so a retry runs again`() {
            val key = UUID.randomUUID()

            repeat(2) {
                create(key, "Refused").andExpect {
                    status { isUnprocessableContent() }
                    jsonPath("$.code") { value("PROBE_NAME_REFUSED") }
                }
            }
            tenant.storedKeys() shouldBe 0
        }

        @Test
        fun `an expired key counts as new, and the clean-up deletes expired keys only`() {
            val expired = UUID.randomUUID()
            val fresh = UUID.randomUUID()
            create(expired, "Sample").andExpect { status { isCreated() } }
            create(fresh, "Sample").andExpect { status { isCreated() } }
            expire(expired)

            create(expired, "Sample").andExpect { header { doesNotExist("Idempotent-Replayed") } }
            tenant.createdCount() shouldBe 3

            expire(expired)
            cleanup.deleteExpiredKeys()
            tenant.storedKeys() shouldBe 1
        }

        @Test
        fun `the key is required`() {
            mvc
                .post("/api/v1/probe/records") {
                    with(frontDesk)
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"name": "Sample"}"""
                }.andExpect {
                    status { isBadRequest() }
                    jsonPath("$.errors[0].field") { value("Idempotency-Key") }
                    jsonPath("$.errors[0].code") { value("Required") }
                }
        }

        private fun create(
            key: UUID,
            name: String,
            staff: RequestPostProcessor = frontDesk,
        ): ResultActionsDsl =
            mvc.post("/api/v1/probe/records") {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key.toString())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "$name"}"""
            }

        private fun frontDeskOf(tenant: TestTenant): RequestPostProcessor =
            signIn.asStaff(tenant, tenants.addStaff(tenant, StandardRole.FRONT_DESK))

        private fun TestTenant.createdCount(): Int =
            asSystem { checkNotNull(transactions.execute { dsl.fetchCount(AUDIT_EVENT, AUDIT_EVENT.ACTION.eq("probe.record.created")) }) }

        private fun TestTenant.storedKeys(): Int = asSystem { checkNotNull(transactions.execute { dsl.fetchCount(IDEMPOTENCY_KEY) }) }

        private fun expire(key: UUID) {
            TestDatabase.executeAsOwner(
                "update platform.idempotency_key set expires_at = now() - interval '1 minute' where idempotency_key = '$key'",
            )
        }
    }
