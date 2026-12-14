package com.labos.catalog.internal.app

import com.labos.catalog.internal.db.BaseTestRepository
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException

@IntegrationTest
@Verifies("REQ-CATL-001")
internal class BaseCatalogueImportTest
    @Autowired
    constructor(
        private val baseTests: BaseTestRepository,
        private val import: BaseCatalogueImport,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        fun `every base test in the catalogue is imported, with its content hash`() {
            val imported = checkNotNull(transactions.execute { baseTests.all() })

            imported.map { it.code } shouldContainExactlyInAnyOrder listOf("HB", "TLC", "GLU-R", "GLU-F", "TSH", "ABO")
            checkNotNull(transactions.execute { baseTests.importedHashes() }) shouldBe imported.associate { it.code to it.contentHash() }
        }

        @Test
        fun `the application can add base tests but not change them`() {
            val refused =
                shouldThrow<SQLException> {
                    TestDatabase.appConnection().use { connection ->
                        connection.createStatement().use {
                            it.executeUpdate("update catalog.base_test set loinc_code = '2345-7' where code = 'HB'")
                        }
                    }
                }
            refused.sqlState shouldBe INSUFFICIENT_PRIVILEGE
        }

        @Test
        fun `the server won't start when a published base test has changed`() {
            val original = checkNotNull(transactions.execute { baseTests.importedHashes() }).getValue("TSH")
            TestDatabase.executeAsOwner("update catalog.base_test set content_hash = repeat('0', 64) where code = 'TSH'")
            try {
                shouldThrow<IllegalStateException> { import.afterSingletonsInstantiated() }.message shouldContain
                    "TSH differs from the one published"
            } finally {
                TestDatabase.executeAsOwner("update catalog.base_test set content_hash = '$original' where code = 'TSH'")
            }
        }

        @Test
        fun `the server won't start when a published base test is missing from the catalogue`() {
            TestDatabase.executeAsOwner(
                """
                insert into catalog.base_test (code, release, name, loinc_code, specimen_code, specimen_name, methods, synonyms,
                  source, approved_by, approved_on, content_hash, imported_at)
                values ('GONE', '2026.12.1', 'Gone', '718-7', '119297000', 'Blood specimen', '{}', '{}', 'Test', 'Test',
                  date '2026-12-14', repeat('0', 64), now())
                """,
            )
            try {
                shouldThrow<IllegalStateException> { import.afterSingletonsInstantiated() }.message shouldContain
                    "GONE was published but is missing from the catalogue"
            } finally {
                TestDatabase.executeAsOwner("delete from catalog.base_test where code = 'GONE'")
            }
        }

        private companion object {
            const val INSUFFICIENT_PRIVILEGE = "42501"
        }
    }
