package com.labos.platform.internal.db

import com.labos.platform.TenantId
import com.labos.platform.TenantStatus
import com.labos.platform.internal.db.jooq.Tables.TENANT
import com.labos.platform.internal.db.jooq.tables.records.TenantRecord
import org.jooq.DSLContext
import org.jooq.impl.DSL.noCondition
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** The global tenant registry (implementation guide §6.3). It has no row-level security. */
@Repository
internal class TenantRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        id: TenantId,
        slug: String,
        legalName: String,
        displayName: String,
        at: OffsetDateTime,
    ) {
        dsl
            .insertInto(TENANT)
            .set(TENANT.ID, id.value)
            .set(TENANT.SLUG, slug)
            .set(TENANT.LEGAL_NAME, legalName)
            .set(TENANT.DISPLAY_NAME, displayName)
            .set(TENANT.STATUS, TenantStatus.ACTIVE.code)
            .set(TENANT.CREATED_AT, at)
            .set(TENANT.UPDATED_AT, at)
            .set(TENANT.VERSION, 1)
            .execute()
    }

    fun findById(id: TenantId): TenantRecord? = dsl.selectFrom(TENANT).where(TENANT.ID.eq(id.value)).fetchOne()

    fun findBySlugs(slugs: Collection<String>): List<TenantRecord> =
        if (slugs.isEmpty()) emptyList() else dsl.selectFrom(TENANT).where(TENANT.SLUG.`in`(slugs)).orderBy(TENANT.DISPLAY_NAME).fetch()

    fun findBySlug(slug: String): TenantRecord? = dsl.selectFrom(TENANT).where(TENANT.SLUG.eq(slug)).fetchOne()

    fun existsBySlug(slug: String): Boolean = dsl.fetchExists(TENANT, TENANT.SLUG.eq(slug))

    /** Up to [limit] tenants in slug order, after [afterSlug] when it is given. */
    fun page(
        afterSlug: String?,
        limit: Int,
    ): List<TenantRecord> =
        dsl
            .selectFrom(TENANT)
            .where(afterSlug?.let { TENANT.SLUG.gt(it) } ?: noCondition())
            .orderBy(TENANT.SLUG)
            .limit(limit)
            .fetch()

    /** Tenants whose data still exists: every tenant that hasn't exited. Used by cross-tenant jobs. */
    fun idsWithData(): List<TenantId> =
        dsl
            .select(TENANT.ID)
            .from(TENANT)
            .where(TENANT.STATUS.ne(TenantStatus.EXITED.code))
            .orderBy(TENANT.ID)
            .fetch { TenantId(it.value1()) }
}
