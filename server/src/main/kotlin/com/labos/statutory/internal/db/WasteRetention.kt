package com.labos.statutory.internal.db

import com.labos.platform.RetainedRecord
import com.labos.platform.RetentionSource
import com.labos.platform.StoredFile
import com.labos.platform.atUtc
import com.labos.statutory.internal.db.jooq.Tables.WASTE_BAG
import com.labos.statutory.internal.db.jooq.Tables.WASTE_HANDOVER
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** Waste handovers past their period, with the bags handed over (ADR-115, ADR-107). */
@Repository
internal class WasteHandoverRetention(
    private val dsl: DSLContext,
) : RetentionSource {
    override val kind = "statutory.waste-handovers"
    override val scheduleKey = "biomedical-waste"

    override fun pastPeriod(
        before: Instant,
        after: UUID?,
        limit: Int,
    ): List<RetainedRecord> =
        dsl
            .select(WASTE_HANDOVER.ID)
            .from(WASTE_HANDOVER)
            .where(WASTE_HANDOVER.HANDED_OVER_AT.lt(before.atUtc()))
            .and(after?.let(WASTE_HANDOVER.ID::gt) ?: DSL.noCondition())
            .orderBy(WASTE_HANDOVER.ID)
            .limit(limit)
            .fetch { RetainedRecord(it.value1()) }

    override fun delete(ids: Set<UUID>): List<StoredFile> {
        dsl.deleteFrom(WASTE_BAG).where(WASTE_BAG.HANDOVER_ID.`in`(ids)).execute()
        dsl.deleteFrom(WASTE_HANDOVER).where(WASTE_HANDOVER.ID.`in`(ids)).execute()
        return emptyList()
    }
}

/** Bags struck off the register, which no handover took (ADR-115, ADR-107). A bag still waiting is never past its period. */
@Repository
internal class StruckWasteBagRetention(
    private val dsl: DSLContext,
) : RetentionSource {
    override val kind = "statutory.struck-waste-bags"
    override val scheduleKey = "biomedical-waste"

    override fun pastPeriod(
        before: Instant,
        after: UUID?,
        limit: Int,
    ): List<RetainedRecord> =
        dsl
            .select(WASTE_BAG.ID)
            .from(WASTE_BAG)
            .where(WASTE_BAG.STRUCK_AT.lt(before.atUtc()))
            .and(after?.let(WASTE_BAG.ID::gt) ?: DSL.noCondition())
            .orderBy(WASTE_BAG.ID)
            .limit(limit)
            .fetch { RetainedRecord(it.value1()) }

    override fun delete(ids: Set<UUID>): List<StoredFile> {
        dsl.deleteFrom(WASTE_BAG).where(WASTE_BAG.ID.`in`(ids)).execute()
        return emptyList()
    }
}
