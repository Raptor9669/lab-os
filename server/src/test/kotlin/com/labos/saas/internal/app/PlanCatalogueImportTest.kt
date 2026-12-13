package com.labos.saas.internal.app

import com.labos.saas.internal.db.PlanRepository
import com.labos.saas.internal.domain.PlanCatalogue
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException

@IntegrationTest
@Verifies("REQ-SAAS-001")
internal class PlanCatalogueImportTest
    @Autowired
    constructor(
        private val catalogue: PlanCatalogue,
        private val plans: PlanRepository,
        private val import: PlanCatalogueImport,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        fun `every version in the catalogue is imported, with its content hash`() {
            val imported = checkNotNull(transactions.execute { plans.importedHashes() })

            imported shouldBe catalogue.versions.associate { (it.plan to it.version) to it.contentHash() }
        }

        @Test
        fun `the application can add plan versions but not change them`() {
            val refused =
                shouldThrow<SQLException> {
                    TestDatabase.appConnection().use { connection ->
                        connection.createStatement().use {
                            it.executeUpdate("update saas.plan_version set tier = 9 where plan_code = 'solo'")
                        }
                    }
                }
            refused.sqlState shouldBe INSUFFICIENT_PRIVILEGE
        }

        @Test
        fun `the server won't start when a published version has changed`() {
            val solo = catalogue.latest("solo")

            fun storeHash(hash: String) =
                TestDatabase.executeAsOwner(
                    "update saas.plan_version set content_hash = '$hash' where plan_code = 'solo' and version = ${solo.version}",
                )

            storeHash("0".repeat(SHA_256_HEX_LENGTH))
            try {
                shouldThrow<IllegalStateException> { import.afterSingletonsInstantiated() }.message shouldContain
                    "solo version ${solo.version} differs from the one published"
            } finally {
                storeHash(solo.contentHash())
            }
        }

        @Test
        fun `the server won't start when a published version is missing from the catalogue`() {
            TestDatabase.executeAsOwner(
                """
                insert into saas.plan_version (plan_code, version, tier, published_on, features, limits, content_hash, imported_at)
                values ('solo', 99, 2, date '2026-12-14', '{}', '{}', repeat('0', 64), now())
                """,
            )
            try {
                shouldThrow<IllegalStateException> { import.afterSingletonsInstantiated() }.message shouldContain
                    "solo version 99 was published but is missing from the catalogue"
            } finally {
                TestDatabase.executeAsOwner("delete from saas.plan_version where plan_code = 'solo' and version = 99")
            }
        }

        private companion object {
            const val INSUFFICIENT_PRIVILEGE = "42501"
            const val SHA_256_HEX_LENGTH = 64
        }
    }
