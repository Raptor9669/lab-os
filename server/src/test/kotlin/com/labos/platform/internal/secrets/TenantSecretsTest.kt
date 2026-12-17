package com.labos.platform.internal.secrets

import com.labos.platform.TenantContext
import com.labos.platform.TenantSecrets
import com.labos.platform.internal.db.jooq.Tables.TENANT_KEYSET
import com.labos.test.IntegrationTest
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.security.GeneralSecurityException
import java.time.Clock
import java.util.UUID

/** Secrets sealed with each lab's own keyset, and opened only where they were sealed (ADR-061). */
@IntegrationTest
@Verifies("REQ-SEC-010")
internal class TenantSecretsTest
    @Autowired
    constructor(
        private val secrets: TenantSecrets,
        private val tenants: TestTenants,
        private val dsl: DSLContext,
        private val key: KeyEncryptionKey,
        private val clock: Clock,
        private val transactionManager: PlatformTransactionManager,
    ) {
        private val transactions = TransactionTemplate(transactionManager)

        @Test
        fun `a secret opens only for the lab, table and row it was sealed for`() {
            val lab = tenants.create()
            val other = tenants.create()
            val row = "integration.provider_account/${UUID.randomUUID()}"
            val sealed = TenantContext.runAs(lab.tenantId) { secrets.seal(SECRET, row) }

            sealed.toString(Charsets.ISO_8859_1).contains(SECRET.toString(Charsets.ISO_8859_1)) shouldBe false
            TenantContext.runAs(lab.tenantId) { secrets.open(sealed, row) } shouldBe SECRET
            shouldThrow<GeneralSecurityException> {
                TenantContext.runAs(lab.tenantId) { secrets.open(sealed, "integration.provider_account/${UUID.randomUUID()}") }
            }
            shouldThrow<GeneralSecurityException> { TenantContext.runAs(other.tenantId) { secrets.open(sealed, row) } }
            shouldThrow<IllegalArgumentException> { TenantContext.runAs(lab.tenantId) { secrets.seal(SECRET, "not a row") } }
        }

        @Test
        fun `each lab has one keyset, stored wrapped, which a server starting afresh opens`() {
            val lab = tenants.create()
            val row = "integration.provider_account/${UUID.randomUUID()}"
            val sealed = TenantContext.runAs(lab.tenantId) { secrets.seal(SECRET, row) }
            // A keyset is made in a transaction of its own, so it stays although the caller's is rolled back.
            TenantContext.runAs(lab.tenantId) {
                transactions.execute { status ->
                    secrets.seal(SECRET, row)
                    status.setRollbackOnly()
                }
            }

            val stored = lab.asSystem { checkNotNull(transactions.execute { dsl.selectFrom(TENANT_KEYSET).fetch() }) }
            stored shouldHaveSize 1
            stored.single().keyReference shouldBe "local"
            stored.single().wrappedKeyset shouldNotBe null

            val afresh = TenantKeysets(dsl, key, clock, transactionManager)
            TenantContext.runAs(lab.tenantId) { afresh.open(sealed, row) } shouldBe SECRET
        }

        private companion object {
            val SECRET = "gateway-key-for-tests-only".toByteArray()
        }
    }
