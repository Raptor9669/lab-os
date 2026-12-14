package com.labos.identity.internal.db

import com.labos.identity.internal.db.jooq.Tables.PATIENT_IMPORT
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** An import of patients from a lab's own LIS, with what it did (ADR-036). */
internal data class PatientImportRecord(
    val id: UUID,
    val rows: Int,
    val added: Int,
    val known: Int,
    val importedAt: Instant,
    val importedBy: UUID?,
)

/** The current tenant's patient imports. Row-level security limits every query to that tenant. */
@Repository
internal class PatientImportRepository(
    private val dsl: DSLContext,
) {
    fun insert(record: PatientImportRecord) {
        dsl
            .insertInto(PATIENT_IMPORT)
            .set(PATIENT_IMPORT.ID, record.id)
            .set(PATIENT_IMPORT.TENANT_ID, TenantContext.current().value)
            .set(PATIENT_IMPORT.ROW_COUNT, record.rows)
            .set(PATIENT_IMPORT.ADDED, record.added)
            .set(PATIENT_IMPORT.KNOWN, record.known)
            .set(PATIENT_IMPORT.IMPORTED_AT, record.importedAt.atUtc())
            .set(PATIENT_IMPORT.IMPORTED_BY, record.importedBy)
            .execute()
    }
}
