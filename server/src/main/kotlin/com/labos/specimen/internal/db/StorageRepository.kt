package com.labos.specimen.internal.db

import com.labos.catalog.Tube
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.db.jooq.Tables.DISPOSAL
import com.labos.specimen.internal.db.jooq.Tables.RETENTION
import com.labos.specimen.internal.db.jooq.Tables.STORAGE
import com.labos.specimen.internal.domain.Position
import com.labos.specimen.internal.domain.RackId
import com.labos.specimen.internal.domain.Step
import com.labos.specimen.internal.domain.WasteCategory
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import com.labos.specimen.internal.db.jooq.Tables.SPECIMEN_ as SPECIMEN

/** Where the current lab's samples are stored, how long each tube type is kept, and their disposals (ADR-064). */
@Repository
internal class StorageRepository(
    private val dsl: DSLContext,
) {
    /** Stores [specimen] at [position] of [rack], or moves it there if it is stored; the database refuses a position taken. */
    fun store(
        specimen: SpecimenId,
        rack: RackId,
        position: Position,
        stored: Step,
    ) {
        dsl
            .insertInto(STORAGE)
            .set(STORAGE.TENANT_ID, TenantContext.current().value)
            .set(STORAGE.SPECIMEN_ID, specimen.value)
            .set(STORAGE.RACK_ID, rack.value)
            .set(STORAGE.POSITION, position.code)
            .set(STORAGE.STORED_AT, stored.at.atUtc())
            .set(STORAGE.STORED_BY, stored.by?.value)
            .onConflict(STORAGE.TENANT_ID, STORAGE.SPECIMEN_ID)
            .doUpdate()
            .set(STORAGE.RACK_ID, rack.value)
            .set(STORAGE.POSITION, position.code)
            .set(STORAGE.STORED_AT, stored.at.atUtc())
            .set(STORAGE.STORED_BY, stored.by?.value)
            .execute()
    }

    /** The positions of [rack] that hold a sample. */
    fun taken(rack: RackId): Set<Position> =
        dsl
            .select(STORAGE.POSITION)
            .from(STORAGE)
            .where(STORAGE.RACK_ID.eq(rack.value), STORAGE.FREED_AT.isNull)
            .fetch { checkNotNull(Position.parse(it.value1())) }
            .toSet()

    /** Records [specimens]' disposal into [category], freeing the positions of those stored. */
    fun dispose(
        specimens: Collection<SpecimenId>,
        category: WasteCategory,
        disposed: Step,
    ) {
        val tenant = TenantContext.current().value
        dsl
            .update(STORAGE)
            .set(STORAGE.FREED_AT, disposed.at.atUtc())
            .where(STORAGE.SPECIMEN_ID.`in`(specimens.map { it.value }), STORAGE.FREED_AT.isNull)
            .execute()
        dsl
            .batchInsert(
                specimens.map {
                    dsl.newRecord(DISPOSAL).apply {
                        tenantId = tenant
                        specimenId = it.value
                        this.category = category.code
                        disposedAt = disposed.at.atUtc()
                        disposedBy = disposed.by?.value
                    }
                },
            ).execute()
    }

    /** The samples stored at [sites] whose tube type's days have passed by [now], the longest stored first. */
    fun due(
        sites: Collection<SiteId>,
        now: Instant,
        limit: Int,
    ): List<SpecimenId> =
        dsl
            .select(STORAGE.SPECIMEN_ID)
            .from(STORAGE)
            .join(SPECIMEN)
            .on(SPECIMEN.TENANT_ID.eq(STORAGE.TENANT_ID), SPECIMEN.ID.eq(STORAGE.SPECIMEN_ID))
            .join(RETENTION)
            .on(RETENTION.TENANT_ID.eq(SPECIMEN.TENANT_ID), RETENTION.TUBE.eq(SPECIMEN.TUBE))
            .where(
                STORAGE.FREED_AT.isNull,
                SPECIMEN.SITE_ID.`in`(sites.map { it.value }),
                RETENTION.DAYS.isNotNull,
                DSL.field(
                    "{0} + make_interval(days => {1})",
                    OffsetDateTime::class.java,
                    STORAGE.STORED_AT,
                    RETENTION.DAYS,
                ).le(now.atUtc()),
            ).orderBy(STORAGE.STORED_AT, STORAGE.SPECIMEN_ID)
            .limit(limit)
            .fetch { SpecimenId(it.value1()) }

    /** The days the lab keeps each tube type it set days for. */
    fun retention(): Map<Tube, Int> =
        dsl
            .selectFrom(RETENTION)
            .where(RETENTION.DAYS.isNotNull)
            .fetch()
            .associate { checkNotNull(Tube.fromCode(it.tube)) to checkNotNull(it.days).toInt() }

    /** Sets each tube type's days, none for a tube type kept until disposed of. */
    fun setRetention(
        days: Map<Tube, Int?>,
        updated: Step,
    ) {
        val tenant = TenantContext.current().value
        days.forEach { (tube, kept) ->
            dsl
                .insertInto(RETENTION)
                .set(RETENTION.TENANT_ID, tenant)
                .set(RETENTION.TUBE, tube.code)
                .set(RETENTION.DAYS, kept?.toShort())
                .set(RETENTION.UPDATED_AT, updated.at.atUtc())
                .set(RETENTION.UPDATED_BY, updated.by?.value)
                .onConflict(RETENTION.TENANT_ID, RETENTION.TUBE)
                .doUpdate()
                .set(RETENTION.DAYS, kept?.toShort())
                .set(RETENTION.UPDATED_AT, updated.at.atUtc())
                .set(RETENTION.UPDATED_BY, updated.by?.value)
                .execute()
        }
    }
}
