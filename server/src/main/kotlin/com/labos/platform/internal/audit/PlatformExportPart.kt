package com.labos.platform.internal.audit

import com.labos.platform.ExportArchive
import com.labos.platform.TenantExportPart
import com.labos.platform.internal.db.jooq.Tables.AUDIT_ANCHOR
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import org.jooq.DSLContext
import tools.jackson.databind.json.JsonMapper
import java.util.HexFormat

/**
 * The platform's share of the tenant export (ADR-091): its tables, less the keyset, the request
 * hashes and the hashes of shared-device tokens and PINs; and the audit chain in a form a lab or
 * an auditor checks without Lab OS (guide §6.4): each sealed event with the canonical JSON that was
 * hashed (chain format 1), and the daily anchors.
 */
internal class PlatformExportPart(
    private val dsl: DSLContext,
    private val hashing: AuditHashing,
    private val mapper: JsonMapper,
) : TenantExportPart(
        module = "platform",
        schema = "platform",
        excludedTables = setOf("tenant_keyset", "idempotency_key"),
        excludedColumns = setOf("shared_device.token_hash", "device_shift.pin_hash"),
    ) {
    override fun write(archive: ExportArchive) {
        dsl
            .selectFrom(AUDIT_EVENT)
            .where(AUDIT_EVENT.SEQ.isNotNull)
            .orderBy(AUDIT_EVENT.SEQ)
            .fetchSize(FETCH_SIZE)
            .fetchLazy()
            .use { cursor ->
                archive.ndjson(
                    "audit/chain.ndjson",
                    cursor.iterator().asSequence().map { event ->
                        val seq = checkNotNull(event.seq) { "unreachable: only sealed events are selected" }
                        mapper.writeValueAsString(
                            mapOf(
                                "seq" to seq,
                                "canonicalJson" to String(hashing.canonicalJson(event.content(seq)), Charsets.UTF_8),
                                "prevHash" to event.prevHash?.let(HEX::formatHex),
                                "hash" to event.hash?.let(HEX::formatHex),
                            ),
                        )
                    },
                )
            }
        val anchors = dsl.selectFrom(AUDIT_ANCHOR).orderBy(AUDIT_ANCHOR.SEQ).fetch()
        archive.csv(
            "audit/anchors.csv",
            listOf("seq", "hash", "anchored_at", "location"),
            anchors.asSequence().map { listOf(it.seq, it.hash, it.anchoredAt, it.location) },
        )
    }

    private companion object {
        const val FETCH_SIZE = 1_000
        val HEX: HexFormat = HexFormat.of()
    }
}
