package com.labos.platform.internal.db

import com.labos.platform.internal.db.jooq.Tables.RULE_PACK_VERSION
import com.labos.platform.internal.rulepacks.RulePackVersion
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** The rule-pack versions this cell has imported (ADR-045). A global table: no tenant's rows. */
@Repository
internal class RulePackRepository(
    private val dsl: DSLContext,
) {
    /** The content hash of every version imported, by `id/version`. */
    fun importedHashes(): Map<String, String> =
        dsl
            .select(RULE_PACK_VERSION.PACK, RULE_PACK_VERSION.VERSION, RULE_PACK_VERSION.CONTENT_HASH)
            .from(RULE_PACK_VERSION)
            .fetch { (pack, version, hash) -> "$pack/$version" to hash }
            .toMap()

    /** Imports [version], unless another server instance just did. */
    fun insertIfAbsent(
        version: RulePackVersion,
        at: OffsetDateTime,
    ) {
        dsl
            .insertInto(RULE_PACK_VERSION)
            .set(RULE_PACK_VERSION.PACK, version.id)
            .set(RULE_PACK_VERSION.VERSION, version.version)
            .set(RULE_PACK_VERSION.CONTENT_HASH, version.contentHash())
            .set(RULE_PACK_VERSION.IMPORTED_AT, at)
            .onConflictDoNothing()
            .execute()
    }
}
