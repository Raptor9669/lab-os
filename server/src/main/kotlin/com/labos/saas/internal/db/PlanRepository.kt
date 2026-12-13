package com.labos.saas.internal.db

import com.labos.saas.internal.db.jooq.Tables.PLAN
import com.labos.saas.internal.db.jooq.Tables.PLAN_VERSION
import com.labos.saas.internal.domain.PlanVersion
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

/** The plan versions imported into this cell's database (global tables, guide §6.3). */
@Repository
internal class PlanRepository(
    private val dsl: DSLContext,
    private val mapper: JsonMapper,
) {
    /** The content hash of every imported version, by plan and version. */
    fun importedHashes(): Map<Pair<String, Int>, String> =
        dsl
            .select(PLAN_VERSION.PLAN_CODE, PLAN_VERSION.VERSION, PLAN_VERSION.CONTENT_HASH)
            .from(PLAN_VERSION)
            .fetch { (plan, version, hash) -> (plan to version) to hash }
            .toMap()

    /** Imports [version], unless another server instance just did. */
    fun insertIfAbsent(
        version: PlanVersion,
        at: OffsetDateTime,
    ) {
        dsl
            .insertInto(PLAN)
            .set(PLAN.CODE, version.plan)
            .set(PLAN.IMPORTED_AT, at)
            .onConflictDoNothing()
            .execute()
        dsl
            .insertInto(PLAN_VERSION)
            .set(PLAN_VERSION.PLAN_CODE, version.plan)
            .set(PLAN_VERSION.VERSION, version.version)
            .set(PLAN_VERSION.TIER, version.tier)
            .set(PLAN_VERSION.PUBLISHED_ON, version.publishedOn)
            .set(PLAN_VERSION.FEATURES, version.features.sorted().toTypedArray())
            .set(PLAN_VERSION.LIMITS, JSONB.valueOf(mapper.writeValueAsString(version.limits.toSortedMap())))
            .set(PLAN_VERSION.CONTENT_HASH, version.contentHash())
            .set(PLAN_VERSION.IMPORTED_AT, at)
            .onConflictDoNothing()
            .execute()
    }
}
