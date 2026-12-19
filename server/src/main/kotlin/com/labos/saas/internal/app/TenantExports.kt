package com.labos.saas.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.ExportStore
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.execute
import com.labos.platform.nowMicros
import com.labos.saas.internal.SaasPermissions
import com.labos.saas.internal.db.TenantExportRepository
import com.labos.saas.internal.domain.ExportStatus
import com.labos.saas.internal.domain.TenantExport
import com.labos.saas.internal.domain.TenantExportNotReady
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.io.InputStream
import java.time.Clock
import java.util.UUID

/** What asking for an export returns, and what a retry with the same key gets again. */
internal data class TenantExportReceipt(
    val exportId: UUID,
)

/** A ready export's zip, opened for download; the caller closes [content]. */
internal class ExportDownload(
    val export: TenantExport,
    val content: InputStream,
)

/**
 * The lab admin's tenant export (REQ-SAAS-010, ADR-091): asking for one, seeing the latest, and
 * downloading one that is ready. Never behind an entitlement: a lab on any plan, or leaving us,
 * exports its whole record (plan §5.2).
 */
@Service
internal class TenantExports(
    private val exports: TenantExportRepository,
    private val scheduler: TenantExportScheduler,
    private val store: ExportStore,
    private val idempotency: Idempotency,
    private val policy: Policy,
    private val auditLog: AuditLog,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    /** The latest exports, the newest first. */
    fun list(): List<TenantExport> {
        policy.require(SaasPermissions.MANAGE_EXPORTS, Purpose.STATUTORY)
        return checkNotNull(readOnly.execute { exports.latest(LIST_SIZE) })
    }

    fun get(id: UUID): TenantExport {
        policy.require(SaasPermissions.MANAGE_EXPORTS, Purpose.STATUTORY)
        return readOnly.execute { exports.find(id) } ?: throw ResourceNotFound(ENTITY)
    }

    /** Asks for an export, prepared in the background; while one is being prepared, that one is the answer. */
    fun request(idempotencyKey: UUID): IdempotentResponse<TenantExportReceipt> {
        policy.require(SaasPermissions.MANAGE_EXPORTS, Purpose.STATUTORY)
        val by = checkNotNull(ActorContext.current().userId) { "The lab admin asks for exports" }
        return idempotency.execute(idempotencyKey, REQUEST_OPERATION, REQUEST) {
            val export = TenantExport(Ids.new(), clock.nowMicros(), by.value, ExportStatus.PREPARING)
            if (exports.insertIfNonePreparing(export)) {
                scheduler.prepare(export.id)
                auditLog.record(AuditEntry("saas.tenant-export.requested", ENTITY, export.id, Purpose.STATUTORY))
                IdempotentResponse.created(TenantExportReceipt(export.id))
            } else {
                val preparing = checkNotNull(exports.preparing()) { "unreachable: the insert was skipped for one being prepared" }
                IdempotentResponse.ok(TenantExportReceipt(preparing.id))
            }
        }
    }

    /** Opens ready export [id] for download, and records that it was downloaded. */
    fun download(id: UUID): ExportDownload {
        policy.require(SaasPermissions.MANAGE_EXPORTS, Purpose.STATUTORY)
        return checkNotNull(
            transactions.execute {
                val export = exports.find(id) ?: throw ResourceNotFound(ENTITY)
                if (!export.downloadableAt(clock.instant())) throw TenantExportNotReady()
                val file = checkNotNull(export.file) { "unreachable: a ready export has its file" }
                val content = store.open(file.name) ?: throw TenantExportNotReady()
                auditLog.record(AuditEntry("saas.tenant-export.downloaded", ENTITY, export.id, Purpose.STATUTORY))
                ExportDownload(export, content)
            },
        )
    }

    private companion object {
        const val LIST_SIZE = 20
        const val REQUEST_OPERATION = "saas.tenant-export.request"
        const val ENTITY = "saas.tenant-export"

        /** The request has no body: the key alone identifies a retry. */
        val REQUEST = emptyMap<String, Any>()
    }
}
