package com.labos.platform.internal.rulepacks

import com.labos.platform.internal.db.RulePackRepository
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

/** Each deployment records the rule-pack versions it brings, and none ever changes (ADR-045). */
@IntegrationTest
@Verifies("REQ-PLAT-020")
internal class RulePackImportTest
    @Autowired
    constructor(
        private val catalogue: RulePackCatalogue,
        private val packs: RulePackRepository,
        private val import: RulePackImport,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        fun `every version in the files is imported, with its content hash`() {
            val imported = checkNotNull(transactions.execute { packs.importedHashes() })

            imported shouldBe catalogue.versions.associate { it.key to it.contentHash() }
        }

        @Test
        fun `the application can add rule-pack versions but not change them`() {
            val refused =
                shouldThrow<SQLException> {
                    TestDatabase.appConnection().use { connection ->
                        connection.createStatement().use {
                            it.executeUpdate("update platform.rule_pack_version set content_hash = repeat('0', 64) where pack = 'in-hr'")
                        }
                    }
                }
            refused.sqlState shouldBe INSUFFICIENT_PRIVILEGE
        }

        @Test
        fun `the server won't start when a published version has changed`() {
            val haryana = catalogue.versions.first { it.key == "in-hr/2027.1" }

            fun storeHash(hash: String) =
                TestDatabase.executeAsOwner(
                    "update platform.rule_pack_version set content_hash = '$hash' where pack = 'in-hr' and version = '2027.1'",
                )

            storeHash("0".repeat(SHA_256_HEX_LENGTH))
            try {
                shouldThrow<IllegalStateException> { import.afterSingletonsInstantiated() }.message shouldContain
                    "in-hr/2027.1 differs from the one published"
            } finally {
                storeHash(haryana.contentHash())
            }
        }

        @Test
        fun `the server won't start when a published version is missing from the files`() {
            TestDatabase.executeAsOwner(
                """
                insert into platform.rule_pack_version (pack, version, content_hash, imported_at)
                values ('in-hr', '2026.1', repeat('0', 64), now())
                """,
            )
            try {
                shouldThrow<IllegalStateException> { import.afterSingletonsInstantiated() }.message shouldContain
                    "in-hr/2026.1 was published but is missing from the files"
            } finally {
                TestDatabase.executeAsOwner("delete from platform.rule_pack_version where pack = 'in-hr' and version = '2026.1'")
            }
        }

        private companion object {
            const val INSUFFICIENT_PRIVILEGE = "42501"
            const val SHA_256_HEX_LENGTH = 64
        }
    }
