package com.labos.results.internal.web

import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.app.ImportHistory
import com.labos.results.internal.web.api.HistoryImportsApi
import com.labos.results.internal.web.api.model.HistoryImportList
import com.labos.results.internal.web.api.model.NewHistoryImport
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.results.internal.domain.HistoryImport as HistoryImportRecord
import com.labos.results.internal.web.api.model.HistoryImport as HistoryImportView

/** Importing the lab's earlier results from its old LIS (contract: contracts/openapi/results/results.yaml, ADR-093). */
@RestController
internal class HistoryImportController(
    private val importer: ImportHistory,
    private val idempotency: Idempotency,
) : HistoryImportsApi {
    @Requires(ResultsPermissions.IMPORT_HISTORY, Purpose.CARE)
    override fun importHistory(
        idempotencyKey: UUID,
        newHistoryImport: NewHistoryImport,
    ): ResponseEntity<HistoryImportView> =
        idempotency
            .execute(idempotencyKey, IMPORT_OPERATION, newHistoryImport) {
                IdempotentResponse.ok(importer.import(newHistoryImport.csv).toView(names = emptyMap()))
            }.toResponseEntity()

    @Requires(ResultsPermissions.IMPORT_HISTORY, Purpose.CARE)
    override fun listHistoryImports(): ResponseEntity<HistoryImportList> {
        val imports = importer.latest()
        return ResponseEntity.ok(HistoryImportList(imports.items.map { it.toView(imports.names) }))
    }

    private fun HistoryImportRecord.toView(names: Map<UserId, String>): HistoryImportView =
        HistoryImportView(
            id = id,
            rows = rows,
            added = added,
            known = known,
            importedAt = importedAt.atUtc(),
            importedBy = names[importedBy],
        )

    private companion object {
        const val IMPORT_OPERATION = "results.history-imports.create"
    }
}
