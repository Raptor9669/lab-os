package com.labos.saas.internal.db

import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.saas.internal.db.jooq.Tables.TENANT_EXPORT
import com.labos.saas.internal.db.jooq.tables.records.TenantExportRecord
import com.labos.saas.internal.domain.ExportFile
import com.labos.saas.internal.domain.ExportStatus
import com.labos.saas.internal.domain.TenantExport
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** The current lab's exports (ADR-091). */
@Repository
internal class TenantExportRepository(
    private val dsl: DSLContext,
) {
    /**
     * Inserts [export], being prepared, unless another export is being prepared: then nothing is
     * inserted and false is returned. A request racing another waits for it, then sees it.
     */
    fun insertIfNonePreparing(export: TenantExport): Boolean {
        check(export.status == ExportStatus.PREPARING) { "A new export is being prepared" }
        return dsl
            .insertInto(TENANT_EXPORT)
            .set(TENANT_EXPORT.ID, export.id)
            .set(TENANT_EXPORT.TENANT_ID, TenantContext.current().value)
            .set(TENANT_EXPORT.REQUESTED_AT, export.requestedAt.atUtc())
            .set(TENANT_EXPORT.REQUESTED_BY, export.requestedBy)
            .set(TENANT_EXPORT.STATUS, export.status.code)
            .onConflict(TENANT_EXPORT.TENANT_ID)
            .where(TENANT_EXPORT.STATUS.eq(ExportStatus.PREPARING.code))
            .doNothing()
            .execute() == 1
    }

    fun find(id: UUID): TenantExport? = dsl.selectFrom(TENANT_EXPORT).where(TENANT_EXPORT.ID.eq(id)).fetchOne()?.let(::toExport)

    /** Export [id], held still until the transaction ends. */
    fun lockAndFind(id: UUID): TenantExport? =
        dsl
            .selectFrom(TENANT_EXPORT)
            .where(TENANT_EXPORT.ID.eq(id))
            .forUpdate()
            .fetchOne()
            ?.let(::toExport)

    /** The export being prepared, if one is. */
    fun preparing(): TenantExport? =
        dsl
            .selectFrom(TENANT_EXPORT)
            .where(TENANT_EXPORT.STATUS.eq(ExportStatus.PREPARING.code))
            .fetchOne()
            ?.let(::toExport)

    /** The latest [limit] exports, the newest first. */
    fun latest(limit: Int): List<TenantExport> =
        dsl
            .selectFrom(TENANT_EXPORT)
            .orderBy(TENANT_EXPORT.REQUESTED_AT.desc(), TENANT_EXPORT.ID)
            .limit(limit)
            .fetch()
            .map(::toExport)

    /** Records how [export] ended, as its fields now say. */
    fun update(export: TenantExport) {
        dsl
            .update(TENANT_EXPORT)
            .set(TENANT_EXPORT.STATUS, export.status.code)
            .set(TENANT_EXPORT.READY_AT, export.readyAt?.atUtc())
            .set(TENANT_EXPORT.EXPIRES_AT, export.expiresAt?.atUtc())
            .set(TENANT_EXPORT.FILE_NAME, export.file?.name)
            .set(TENANT_EXPORT.SIZE_BYTES, export.file?.sizeBytes)
            .set(TENANT_EXPORT.SHA256, export.file?.sha256)
            .set(TENANT_EXPORT.FILES, export.file?.files)
            .set(TENANT_EXPORT.ROWS, export.file?.rows)
            .set(TENANT_EXPORT.FAILED_AT, export.failedAt?.atUtc())
            .set(TENANT_EXPORT.EXPIRED_AT, export.expiredAt?.atUtc())
            .where(TENANT_EXPORT.ID.eq(export.id))
            .execute()
    }

    private fun toExport(record: TenantExportRecord): TenantExport =
        TenantExport(
            id = record.id,
            requestedAt = record.requestedAt.toInstant(),
            requestedBy = record.requestedBy,
            status = ExportStatus.fromCode(record.status),
            file =
                record.fileName?.let {
                    ExportFile(
                        name = it,
                        sizeBytes = checkNotNull(record.sizeBytes),
                        sha256 = checkNotNull(record.sha256),
                        files = checkNotNull(record.files),
                        rows = checkNotNull(record.rows),
                    )
                },
            readyAt = record.readyAt?.toInstant(),
            expiresAt = record.expiresAt?.toInstant(),
            failedAt = record.failedAt?.toInstant(),
            expiredAt = record.expiredAt?.toInstant(),
        )
}
