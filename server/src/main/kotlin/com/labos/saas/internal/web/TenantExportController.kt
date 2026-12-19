package com.labos.saas.internal.web

import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import com.labos.saas.internal.SaasPermissions
import com.labos.saas.internal.app.TenantExports
import com.labos.saas.internal.domain.TenantExport
import com.labos.saas.internal.web.api.ExportsApi
import com.labos.saas.internal.web.api.model.TenantExportList
import org.springframework.core.io.InputStreamResource
import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.util.HexFormat
import java.util.UUID
import com.labos.saas.internal.web.api.model.TenantExport as TenantExportView

/** The lab admin's tenant exports (REQ-SAAS-010, ADR-091). */
@RestController
internal class TenantExportController(
    private val exports: TenantExports,
    private val clock: Clock,
) : ExportsApi {
    @Requires(SaasPermissions.MANAGE_EXPORTS, Purpose.STATUTORY)
    override fun listTenantExports(): ResponseEntity<TenantExportList> =
        ResponseEntity.ok(TenantExportList(exports.list().map { it.toView(clock) }))

    @Requires(SaasPermissions.MANAGE_EXPORTS, Purpose.STATUTORY)
    override fun requestTenantExport(idempotencyKey: UUID): ResponseEntity<TenantExportView> {
        val receipt = exports.request(idempotencyKey)
        val export = exports.get(receipt.body.exportId).toView(clock)
        return IdempotentResponse(receipt.status, export, receipt.replayed).toResponseEntity()
    }

    @Requires(SaasPermissions.MANAGE_EXPORTS, Purpose.STATUTORY)
    override fun downloadTenantExport(exportId: UUID): ResponseEntity<Resource> {
        val download = exports.download(exportId)
        val file = checkNotNull(download.export.file) { "unreachable: a downloadable export has its file" }
        val day = checkNotNull(download.export.readyAt).atUtc().toLocalDate()
        return ResponseEntity
            .ok()
            .contentType(ZIP)
            .contentLength(file.sizeBytes)
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("lab-export-$day.zip").build().toString())
            .body(InputStreamResource(download.content))
    }

    private companion object {
        val ZIP: MediaType = MediaType.parseMediaType("application/zip")
    }
}

private fun TenantExport.toView(clock: Clock): TenantExportView =
    TenantExportView(
        id = id,
        requestedAt = requestedAt.atUtc(),
        state = TenantExportView.State.forValue(stateAt(clock.instant()).code),
        readyAt = readyAt?.atUtc(),
        expiresAt = expiresAt?.atUtc(),
        sizeBytes = file?.sizeBytes,
        sha256 = file?.sha256?.let(HexFormat.of()::formatHex),
        files = file?.files,
        rows = file?.rows,
    )
