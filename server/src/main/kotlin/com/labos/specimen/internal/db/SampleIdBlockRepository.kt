package com.labos.specimen.internal.db

import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.specimen.internal.db.jooq.Tables.SAMPLE_ID_BLOCK
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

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
    ) {
        dsl
            .insertInto(SAMPLE_ID_BLOCK)
            .set(SAMPLE_ID_BLOCK.ID, block.id)
            .set(SAMPLE_ID_BLOCK.TENANT_ID, TenantContext.current().value)
            .set(SAMPLE_ID_BLOCK.SITE_ID, site.value)
            .set(SAMPLE_ID_BLOCK.FIRST_VALUE, block.first)
            .set(SAMPLE_ID_BLOCK.LAST_VALUE, block.last)
            .set(SAMPLE_ID_BLOCK.CREATED_AT, at.atUtc())
            .execute()
    }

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
}
