package com.labos.identity.internal.app

import com.labos.identity.PatientId
import com.labos.identity.internal.IdentityPermissions
import com.labos.identity.internal.db.PatientImportRecord
import com.labos.identity.internal.db.PatientImportRepository
import com.labos.identity.internal.db.PatientNumberSeries
import com.labos.identity.internal.db.PatientRepository
import com.labos.identity.internal.domain.InvalidPatientImport
import com.labos.identity.internal.domain.Patient
import com.labos.identity.internal.files.PatientCsv
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.CsvRead
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** What an import of patients did. */
internal data class PatientImportResult(
    val added: Int,
    val known: Int,
)

/**
 * Imports patients from the lab's own LIS (REQ-IDEN-010, ADR-036), on every plan: adds those whose
 * lab reference Lab OS doesn't know yet, and leaves the rest as they are. A file with an invalid
 * row changes nothing. The controller makes retries safe with an idempotency key.
 *
 * Imported patients publish no PatientRegistered: they registered at the lab long ago, and
 * nothing should treat them as people who have just arrived.
 */
@Service
internal class ImportPatients(
    private val policy: Policy,
    private val patients: PatientRepository,
    private val numbers: PatientNumberSeries,
    private val imports: PatientImportRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun import(csv: String): PatientImportResult {
        policy.require(IdentityPermissions.IMPORT, Purpose.CARE)
        val now = clock.nowMicros()
        val rows =
            when (val read = PatientCsv.read(csv, today = now.atZone(IST).toLocalDate())) {
                is CsvRead.Rows -> read.rows
                is CsvRead.Invalid -> throw InvalidPatientImport(read.errors)
            }
        // The counter first: registrations and other imports queue behind this one, so the lab
        // references found new here are still new when they are written.
        numbers.hold()
        val known = patients.knownLabReferences(rows.mapNotNull { it.labReference })
        val added = rows.filter { it.labReference !in known }
        val importId = Ids.new()
        val by = ActorContext.current().userId?.value
        imports.insert(PatientImportRecord(importId, rows.size, added.size, rows.size - added.size, now, by))
        patients.insertAll(
            added.zip(numbers.next(added.size)) { details, number -> Patient(PatientId.new(), number, details, now, version = 1) },
            importId,
            by,
        )
        val result = PatientImportResult(added = added.size, known = rows.size - added.size)
        auditLog.record(
            AuditEntry(
                "identity.patient-list.imported",
                "identity.patient-import",
                importId,
                Purpose.CARE,
                detail = mapOf("rows" to rows.size, "added" to result.added, "known" to result.known),
            ),
        )
        return result
    }
}
