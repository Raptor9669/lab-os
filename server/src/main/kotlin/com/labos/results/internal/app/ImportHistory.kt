package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.catalog.Tests
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.CsvRead
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.results.internal.ResultsFeatures
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.db.HistoryRepository
import com.labos.results.internal.domain.HistoryImport
import com.labos.results.internal.domain.InvalidHistoryImport
import com.labos.results.internal.files.HistoryCsv
import com.labos.results.internal.files.HistoryLookup
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.Locale

/** The imports of earlier results, the latest first, with who ran each. */
internal data class HistoryImports(
    val items: List<HistoryImport>,
    val names: Map<UserId, String>,
)

/**
 * Imports the lab's earlier results from its old LIS (REQ-RSLT-017, ADR-093): adds the values not
 * imported yet, and counts the rest. A file with an invalid row changes nothing. The controller
 * makes retries safe with an idempotency key.
 *
 * Migrated results publish no events: they are history, which delta checks and the report's
 * earlier results read, and nothing should treat them as values just recorded.
 */
@Service
internal class ImportHistory(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val patients: Patients,
    private val tests: Tests,
    private val history: HistoryRepository,
    private val names: StaffNames,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun import(csv: String): HistoryImport {
        entitlements.require(ResultsFeatures.RESULTS)
        policy.require(ResultsPermissions.IMPORT_HISTORY, Purpose.CARE)
        val now = clock.nowMicros()
        val values =
            when (val read = HistoryCsv.read(csv, now, lookup)) {
                is CsvRead.Rows -> read.rows
                is CsvRead.Invalid -> throw InvalidHistoryImport(read.errors)
            }
        val known = history.known(values.map { it.key })
        val added = values.filter { it.key !in known }
        val by = checkNotNull(ActorContext.current().userId) { "Staff import earlier results" }
        val import = HistoryImport(Ids.new(), values.size, added.size, values.size - added.size, now, by)
        history.insert(import, added)
        auditLog.record(
            AuditEntry(
                "results.history.imported",
                "results.history-import",
                import.id,
                Purpose.CARE,
                detail = mapOf("rows" to import.rows, "added" to import.added, "known" to import.known),
            ),
        )
        return import
    }

    /** The latest imports, as the lab admin reviews them. */
    @Transactional(readOnly = true)
    fun latest(): HistoryImports {
        entitlements.requireReadable(ResultsFeatures.RESULTS)
        policy.require(ResultsPermissions.IMPORT_HISTORY, Purpose.CARE)
        val items = history.latestImports(LISTED)
        return HistoryImports(items, names.of(items.mapTo(HashSet()) { it.importedBy }))
    }

    /** The patients and active test versions a file names, each looked up once for the file. */
    private val lookup =
        object : HistoryLookup {
            override fun patients(
                references: Set<String>,
            ): Map<String, PatientId> = this@ImportHistory.patients.withLabReferences(references)

            override fun tests(codes: Set<String>): Map<String, TestVersionDetails> {
                val active = tests.approved().filter { it.code.uppercase(Locale.ROOT) in codes }
                val versions = tests.versions(active.map { it.versionId })
                return active.mapNotNull { test -> versions[test.versionId]?.let { test.code.uppercase(Locale.ROOT) to it } }.toMap()
            }
        }

    private companion object {
        const val LISTED = 50
    }
}
