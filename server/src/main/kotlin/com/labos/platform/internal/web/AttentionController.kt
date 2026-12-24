package com.labos.platform.internal.web

import com.labos.platform.NoPermissionRequired
import com.labos.platform.atUtc
import com.labos.platform.internal.app.FindAttention
import com.labos.platform.internal.web.api.AttentionApi
import com.labos.platform.internal.web.api.model.AttentionItem
import com.labos.platform.internal.web.api.model.AttentionKind
import com.labos.platform.internal.web.api.model.AttentionList
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController

/** What waits for the signed-in staff member (contract: contracts/openapi/platform/platform.yaml, ADR-150). */
@RestController
internal class AttentionController(
    private val attention: FindAttention,
) : AttentionApi {
    @NoPermissionRequired("Every staff member may ask; each module lists only what they may act on")
    override fun listAttention(): ResponseEntity<AttentionList> =
        ResponseEntity.ok(
            AttentionList(attention.items().map { AttentionItem(AttentionKind.forValue(it.kind.code), it.count, it.dueAt?.atUtc()) }),
        )
}
