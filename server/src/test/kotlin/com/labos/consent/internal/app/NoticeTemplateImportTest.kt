package com.labos.consent.internal.app

import com.labos.consent.internal.db.NoticeTemplateRepository
import com.labos.consent.internal.files.NoticeTemplateFile
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException

@IntegrationTest
@Verifies("REQ-CONS-001")
internal class NoticeTemplateImportTest
    @Autowired
    constructor(
        private val templates: NoticeTemplateRepository,
        private val import: NoticeTemplateImport,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        fun `every template version is imported exactly as its file has it`() {
            val files = NoticeTemplateFile.readAll(PathMatchingResourcePatternResolver().getResources(TEST_TEMPLATES).toList())

            checkNotNull(transactions.execute { templates.all() }) shouldBe files
            files.map { "${it.id} v${it.version}" } shouldBe listOf("patient v1", "patient v2")
        }

        @Test
        fun `the application can add templates but not change them`() {
            val refused =
                shouldThrow<SQLException> {
                    TestDatabase.appConnection().use { connection ->
                        connection.createStatement().use {
                            it.executeUpdate("update consent.notice_template set approved_by = 'Someone' where template = 'patient'")
                        }
                    }
                }
            refused.sqlState shouldBe INSUFFICIENT_PRIVILEGE
        }

        @Test
        fun `the server won't start when a published template has changed`() {
            TestDatabase.executeAsOwner(
                "update consent.notice_template set approval_reference = 'Changed' where template = 'patient' and version = 1",
            )
            try {
                shouldThrow<IllegalStateException> { import.afterSingletonsInstantiated() }.message shouldContain
                    "patient v1 differs from the one published"
            } finally {
                TestDatabase.executeAsOwner(
                    "update consent.notice_template set approval_reference = 'None' where template = 'patient' and version = 1",
                )
            }
        }

        @Test
        fun `the server won't start when a published template's file is missing`() {
            TestDatabase.executeAsOwner(
                """
                insert into consent.notice_template
                select 'gone', version, approved_by, approved_on, approval_reference, purposes, texts, imported_at
                from consent.notice_template where template = 'patient' and version = 1
                """,
            )
            try {
                shouldThrow<IllegalStateException> { import.afterSingletonsInstantiated() }.message shouldContain
                    "gone v1 was published but its file is missing"
            } finally {
                TestDatabase.executeAsOwner("delete from consent.notice_template where template = 'gone'")
            }
        }

        private companion object {
            const val TEST_TEMPLATES = "classpath:consent/test-notices/*/*.yaml"
            const val INSUFFICIENT_PRIVILEGE = "42501"
        }
    }
