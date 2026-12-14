package com.labos.catalog.internal.app

import com.labos.catalog.internal.CatalogFeatures
import com.labos.catalog.internal.CatalogPermissions
import com.labos.catalog.internal.db.BaseTestRepository
import com.labos.catalog.internal.db.TestMappingRepository
import com.labos.catalog.internal.domain.InvalidTestList
import com.labos.catalog.internal.domain.TestMapping
import com.labos.catalog.internal.domain.TestNameMatcher
import com.labos.catalog.internal.files.CatalogueCsv
import com.labos.catalog.internal.files.CsvRead
import com.labos.catalog.internal.files.TestListRow
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** What an import of a lab's test list did. */
internal data class TestListImportResult(
    val added: Int,
    val renamed: Int,
    val unchanged: Int,
    val suggested: Int,
)

/**
 * Imports the current lab's test list (REQ-CATL-002): adds new codes, with a base test suggested
 * from an exact name match, and sends renamed ones back to review. A list with an invalid row
 * changes nothing. The controller makes retries safe with an idempotency key.
 */
@Service
internal class ImportTestList(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val baseTests: BaseTestRepository,
    private val mappings: TestMappingRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun import(csv: String): TestListImportResult {
        entitlements.require(CatalogFeatures.TESTS)
        policy.require(CatalogPermissions.IMPORT, Purpose.QUALITY)
        val rows =
            when (val read = CatalogueCsv.readTestList(csv)) {
                is CsvRead.Rows -> read.rows
                is CsvRead.Invalid -> throw InvalidTestList(read.errors)
            }
        val matcher = TestNameMatcher(baseTests.all())
        val known = mappings.findByCodes(rows.map { it.code })
        val now = clock.nowMicros()
        val by = ActorContext.current().userId?.value

        val outcomes = rows.map { row -> apply(row, known[row.code], matcher, now, by) }
        val result =
            TestListImportResult(
                added = outcomes.count { it == Outcome.ADDED || it == Outcome.ADDED_WITH_SUGGESTION },
                renamed = outcomes.count { it == Outcome.RENAMED || it == Outcome.RENAMED_WITH_SUGGESTION },
                unchanged = outcomes.count { it == Outcome.UNCHANGED },
                suggested = outcomes.count { it == Outcome.ADDED_WITH_SUGGESTION || it == Outcome.RENAMED_WITH_SUGGESTION },
            )
        auditLog.record(
            AuditEntry(
                "catalog.test-list.imported",
                "catalog.test-list",
                entityId = null,
                purpose = Purpose.QUALITY,
                detail = mapOf("added" to result.added, "renamed" to result.renamed, "unchanged" to result.unchanged),
            ),
        )
        return result
    }

    private fun apply(
        row: TestListRow,
        existing: TestMapping?,
        matcher: TestNameMatcher,
        now: Instant,
        by: UUID?,
    ): Outcome {
        if (existing == null) {
            val mapping = TestMapping.imported(Ids.new(), row.code, row.name, matcher.suggest(row.name), now)
            mappings.insert(mapping, now, by)
            return if (mapping.suggested) Outcome.ADDED_WITH_SUGGESTION else Outcome.ADDED
        }
        val renamed = existing.renamed(row.name, matcher.suggest(row.name), now)
        if (renamed == existing) return Outcome.UNCHANGED
        // The lock is the transaction: a concurrent change to this test makes the whole import fail.
        check(mappings.update(renamed, now, by)) { "Test mapping ${existing.id} changed during the import" }
        return if (renamed.suggested && !existing.suggested) Outcome.RENAMED_WITH_SUGGESTION else Outcome.RENAMED
    }

    private enum class Outcome { ADDED, ADDED_WITH_SUGGESTION, RENAMED, RENAMED_WITH_SUGGESTION, UNCHANGED }
}
