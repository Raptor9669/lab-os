package com.labos.specimen.internal.db

import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.specimen.internal.db.jooq.Tables.SAMPLE_ID_BLOCK
import com.labos.specimen.internal.db.jooq.Tables.SPECIMEN_
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** Whether a block is drawn by labelling, or kept for a site's pre-printed downtime labels (ADR-092). */
internal enum class BlockKind(
    val code: String,
) {
    NORMAL("normal"),
    DOWNTIME("downtime"),
}

/** A site's downtime block, with how many of its sample IDs back-entry has used. */
internal data class DowntimeBlock(
    val id: UUID,
    val siteId: SiteId,
    val first: Int,
    val last: Int,
    val used: Int,
    val createdAt: Instant,
) {
    val size: Int get() = last - first + 1
}

/** A site's run of sample serials, and how far it has been drawn. */
internal data class SampleIdBlock(
    val id: UUID,
    val first: Int,
    val last: Int,
    /** The last serial drawn, or null before the first. */
    val lastDrawn: Int?,
) {
    /** The serial the block gives next, or null when it is used up. */
    val next: Int? get() = ((lastDrawn ?: (first - 1)) + 1).takeIf { it <= last }
}

/** The current lab's sample-ID blocks (ADR-041). */
@Repository
internal class SampleIdBlockRepository(
    private val dsl: DSLContext,
) {
    /** Holds [site]'s sample IDs still until the transaction ends, so each serial is drawn once. */
    fun lockSite(site: SiteId) = advisoryLock("specimen.ids:${TenantContext.current()}:$site")

    /** Holds the lab's blocks still until the transaction ends, so no two blocks overlap. */
    fun lockLab() = advisoryLock("specimen.blocks:${TenantContext.current()}")

    /** [site]'s first block not yet used up, or null when it has none. */
    fun open(site: SiteId): SampleIdBlock? =
        dsl
            .selectFrom(SAMPLE_ID_BLOCK)
            .where(
                SAMPLE_ID_BLOCK.SITE_ID.eq(site.value),
                SAMPLE_ID_BLOCK.KIND.eq(BlockKind.NORMAL.code),
                SAMPLE_ID_BLOCK.LAST_DRAWN.isNull.or(SAMPLE_ID_BLOCK.LAST_DRAWN.lt(SAMPLE_ID_BLOCK.LAST_VALUE)),
            ).orderBy(SAMPLE_ID_BLOCK.FIRST_VALUE)
            .limit(1)
            .fetchOne { SampleIdBlock(it.id, it.firstValue, it.lastValue, it.lastDrawn) }

    /** The last serial of the lab's blocks, or 0 before its first block. */
    fun lastAllocated(): Int = dsl.select(DSL.max(SAMPLE_ID_BLOCK.LAST_VALUE)).from(SAMPLE_ID_BLOCK).fetchOne()?.value1() ?: 0

    fun insert(
        site: SiteId,
        block: SampleIdBlock,
        at: Instant,
        kind: BlockKind = BlockKind.NORMAL,
        by: UserId? = null,
    ) {
        dsl
            .insertInto(SAMPLE_ID_BLOCK)
            .set(SAMPLE_ID_BLOCK.ID, block.id)
            .set(SAMPLE_ID_BLOCK.TENANT_ID, TenantContext.current().value)
            .set(SAMPLE_ID_BLOCK.SITE_ID, site.value)
            .set(SAMPLE_ID_BLOCK.FIRST_VALUE, block.first)
            .set(SAMPLE_ID_BLOCK.LAST_VALUE, block.last)
            .set(SAMPLE_ID_BLOCK.CREATED_AT, at.atUtc())
            .set(SAMPLE_ID_BLOCK.KIND, kind.code)
            .set(SAMPLE_ID_BLOCK.CREATED_BY, by?.value)
            .execute()
    }

    /** The lab's downtime blocks at [sites], the newest first, each with how many of its IDs are used. */
    fun downtime(sites: Collection<SiteId>): List<DowntimeBlock> {
        val used =
            DSL
                .selectCount()
                .from(SPECIMEN_)
                .where(
                    SPECIMEN_.SITE_ID.eq(SAMPLE_ID_BLOCK.SITE_ID),
                    SERIAL.between(SAMPLE_ID_BLOCK.FIRST_VALUE, SAMPLE_ID_BLOCK.LAST_VALUE),
                ).asField<Int>("used")
        return dsl
            .select(SAMPLE_ID_BLOCK.asterisk(), used)
            .from(SAMPLE_ID_BLOCK)
            .where(SAMPLE_ID_BLOCK.KIND.eq(BlockKind.DOWNTIME.code), SAMPLE_ID_BLOCK.SITE_ID.`in`(sites.map { it.value }))
            .orderBy(SAMPLE_ID_BLOCK.FIRST_VALUE.desc())
            .fetch { row ->
                DowntimeBlock(
                    id = row[SAMPLE_ID_BLOCK.ID],
                    siteId = SiteId(row[SAMPLE_ID_BLOCK.SITE_ID]),
                    first = row[SAMPLE_ID_BLOCK.FIRST_VALUE],
                    last = row[SAMPLE_ID_BLOCK.LAST_VALUE],
                    used = row[used],
                    createdAt = row[SAMPLE_ID_BLOCK.CREATED_AT].toInstant(),
                )
            }
    }

    /** Downtime block [id], or null when the lab has none. */
    fun downtimeBlock(id: UUID): DowntimeBlock? = downtimeWhere(SAMPLE_ID_BLOCK.ID.eq(id))

    /** [site]'s downtime block holding [serial], or null when none does. */
    fun downtimeBlockOf(
        site: SiteId,
        serial: Int,
    ): DowntimeBlock? =
        downtimeWhere(
            SAMPLE_ID_BLOCK.SITE_ID.eq(site.value),
            DSL.inline(serial).between(SAMPLE_ID_BLOCK.FIRST_VALUE, SAMPLE_ID_BLOCK.LAST_VALUE),
        )

    private fun downtimeWhere(vararg conditions: Condition): DowntimeBlock? =
        dsl
            .selectFrom(SAMPLE_ID_BLOCK)
            .where(SAMPLE_ID_BLOCK.KIND.eq(BlockKind.DOWNTIME.code), *conditions)
            .fetchOne { DowntimeBlock(it.id, SiteId(it.siteId), it.firstValue, it.lastValue, used = 0, it.createdAt.toInstant()) }

    /** Records [serial] as the last drawn from [block]. */
    fun drawn(
        block: UUID,
        serial: Int,
    ) {
        dsl.update(SAMPLE_ID_BLOCK).set(SAMPLE_ID_BLOCK.LAST_DRAWN, serial).where(SAMPLE_ID_BLOCK.ID.eq(block)).execute()
    }

    private fun advisoryLock(name: String) {
        dsl.select(DSL.field("pg_advisory_xact_lock(hashtextextended({0}, 0))", Any::class.java, name)).fetch()
    }

    private companion object {
        /** A sample ID's serial: its first 9 digits. */
        val SERIAL: Field<Int> = DSL.field("cast(substr({0}, 1, 9) as integer)", Int::class.java, SPECIMEN_.SAMPLE_ID)
    }
}
