package com.labos.specimen.internal.db

import com.labos.catalog.Tube
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.db.jooq.Tables.STORAGE
import com.labos.specimen.internal.db.jooq.Tables.STORAGE_RACK
import com.labos.specimen.internal.db.jooq.tables.records.StorageRackRecord
import com.labos.specimen.internal.domain.Placement
import com.labos.specimen.internal.domain.Position
import com.labos.specimen.internal.domain.Rack
import com.labos.specimen.internal.domain.RackId
import com.labos.specimen.internal.domain.RackTemperature
import com.labos.specimen.internal.domain.SampleId
import com.labos.specimen.internal.domain.Step
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import com.labos.specimen.internal.db.jooq.Tables.SPECIMEN_ as SPECIMEN

/** The current lab's racks, and the samples stored in them (ADR-064). */
@Repository
internal class RackRepository(
    private val dsl: DSLContext,
) {
    fun insert(rack: Rack) {
        dsl
            .insertInto(STORAGE_RACK)
            .set(STORAGE_RACK.ID, rack.id.value)
            .set(STORAGE_RACK.TENANT_ID, TenantContext.current().value)
            .set(STORAGE_RACK.SITE_ID, rack.siteId.value)
            .set(STORAGE_RACK.NAME, rack.name)
            .set(STORAGE_RACK.ROW_COUNT, rack.rows.toShort())
            .set(STORAGE_RACK.COLUMN_COUNT, rack.columns.toShort())
            .set(STORAGE_RACK.TEMPERATURE, rack.temperature.code)
            .set(STORAGE_RACK.CREATED_AT, rack.createdAt.atUtc())
            .set(STORAGE_RACK.CREATED_BY, rack.createdBy?.value)
            .execute()
    }

    /** [id], held still until the transaction ends when [lock], so samples are placed in it one at a time. */
    fun find(
        id: RackId,
        lock: Boolean = false,
    ): Rack? {
        val query = dsl.selectFrom(STORAGE_RACK).where(STORAGE_RACK.ID.eq(id.value))
        return (if (lock) query.forUpdate() else query).fetchOne()?.let(::toRack)
    }

    /** The racks in use at [sites], by site and name. */
    fun inUse(sites: Collection<SiteId>): List<Rack> =
        dsl
            .selectFrom(STORAGE_RACK)
            .where(STORAGE_RACK.SITE_ID.`in`(sites.map { it.value }), STORAGE_RACK.RETIRED_AT.isNull)
            .orderBy(STORAGE_RACK.SITE_ID, DSL.lower(STORAGE_RACK.NAME))
            .fetch(::toRack)

    /** Whether another of [site]'s racks in use is named [name], whatever its case. */
    fun nameTaken(
        site: SiteId,
        name: String,
    ): Boolean =
        dsl.fetchExists(
            STORAGE_RACK,
            STORAGE_RACK.SITE_ID.eq(site.value),
            STORAGE_RACK.RETIRED_AT.isNull,
            DSL.lower(STORAGE_RACK.NAME).eq(name.lowercase()),
        )

    fun retire(
        id: RackId,
        retired: Step,
    ) {
        dsl
            .update(STORAGE_RACK)
            .set(STORAGE_RACK.RETIRED_AT, retired.at.atUtc())
            .set(STORAGE_RACK.RETIRED_BY, retired.by?.value)
            .where(STORAGE_RACK.ID.eq(id.value))
            .execute()
    }

    /** How many samples each of [racks] holds. */
    fun occupied(racks: Collection<RackId>): Map<RackId, Int> =
        dsl
            .select(STORAGE.RACK_ID, DSL.count())
            .from(STORAGE)
            .where(STORAGE.RACK_ID.`in`(racks.map { it.value }), STORAGE.FREED_AT.isNull)
            .groupBy(STORAGE.RACK_ID)
            .fetchMap({ RackId(it.value1()) }, { it.value2() })

    /** The samples in [rack], row by row. */
    fun placements(rack: RackId): List<Placement> =
        dsl
            .select(STORAGE.POSITION, STORAGE.SPECIMEN_ID, SPECIMEN.SAMPLE_ID, SPECIMEN.TUBE, STORAGE.STORED_AT)
            .from(STORAGE)
            .join(SPECIMEN)
            .on(SPECIMEN.TENANT_ID.eq(STORAGE.TENANT_ID), SPECIMEN.ID.eq(STORAGE.SPECIMEN_ID))
            .where(STORAGE.RACK_ID.eq(rack.value), STORAGE.FREED_AT.isNull)
            .fetch { record ->
                Placement(
                    position = checkNotNull(Position.parse(record.value1())),
                    specimenId = SpecimenId(record.value2()),
                    sampleId = SampleId.stored(record.value3()),
                    tube = checkNotNull(Tube.fromCode(record.value4())),
                    storedAt = record.value5().toInstant(),
                )
            }.sortedBy { it.position }

    private fun toRack(record: StorageRackRecord): Rack =
        Rack(
            id = RackId(record.id),
            siteId = SiteId(record.siteId),
            name = record.name,
            rows = record.rowCount.toInt(),
            columns = record.columnCount.toInt(),
            temperature = RackTemperature.fromCode(record.temperature),
            createdAt = record.createdAt.toInstant(),
            createdBy = record.createdBy?.let(::UserId),
            retiredAt = record.retiredAt?.toInstant(),
        )
}
