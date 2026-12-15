package com.labos.specimen.internal.db

import com.labos.catalog.Tube
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.db.jooq.Tables.SPECIMEN_ITEM
import com.labos.specimen.internal.db.jooq.tables.records.SpecimenRecord
import com.labos.specimen.internal.domain.SampleId
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.SpecimenStatus
import com.labos.specimen.internal.domain.Step
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID
import com.labos.specimen.internal.db.jooq.Tables.SPECIMEN_ as SPECIMEN

/** The current lab's samples and the tests they carry. */
@Repository
internal class SpecimenRepository(
    private val dsl: DSLContext,
) {
    /** Holds [visit]'s labels still until the transaction ends, so they are made once. */
    fun lockVisit(visit: VisitId) {
        dsl
            .select(
                DSL.field(
                    "pg_advisory_xact_lock(hashtextextended({0}, 0))",
                    Any::class.java,
                    "specimen.visit:${TenantContext.current()}:$visit",
                ),
            ).fetch()
    }

    fun isLabelled(visit: VisitId): Boolean = dsl.fetchExists(SPECIMEN, SPECIMEN.VISIT_ID.eq(visit.value))

    fun insert(specimens: List<Specimen>) {
        val tenant = TenantContext.current().value
        dsl
            .batchInsert(
                specimens.map {
                    dsl.newRecord(SPECIMEN).apply {
                        id = it.id.value
                        tenantId = tenant
                        siteId = it.siteId.value
                        sampleId = it.sampleId.value
                        visitId = it.visitId.value
                        position = it.position.toShort()
                        tube = it.tube.code
                        status = it.status.code
                        labelledAt = it.labelled.at.atUtc()
                        labelledBy = it.labelled.by?.value
                    }
                },
            ).execute()
        dsl
            .batchInsert(
                specimens.flatMap { specimen ->
                    specimen.items.map { item ->
                        dsl.newRecord(SPECIMEN_ITEM).apply {
                            tenantId = tenant
                            specimenId = specimen.id.value
                            orderItemId = item.value
                        }
                    }
                },
            ).execute()
    }

    /** [id], held still until the transaction ends, or null when the lab has no such sample. */
    fun lockAndFind(
        id: SpecimenId,
    ): Specimen? = withItems(dsl.selectFrom(SPECIMEN).where(SPECIMEN.ID.eq(id.value)).forUpdate().fetch()).singleOrNull()

    fun find(id: SpecimenId): Specimen? = all(SPECIMEN.ID.eq(id.value)).singleOrNull()

    fun find(sampleId: SampleId): Specimen? = all(SPECIMEN.SAMPLE_ID.eq(sampleId.value)).singleOrNull()

    /** [visit]'s samples, in the order of draw. */
    fun ofVisit(visit: VisitId): List<Specimen> = all(SPECIMEN.VISIT_ID.eq(visit.value))

    /** Records [specimen]'s status and steps as they now are; the steps already recorded never change. */
    fun update(specimen: Specimen) {
        dsl
            .update(SPECIMEN)
            .set(SPECIMEN.STATUS, specimen.status.code)
            .set(SPECIMEN.COLLECTED_AT, specimen.collected?.at?.atUtc())
            .set(SPECIMEN.COLLECTED_BY, specimen.collected?.by?.value)
            .set(SPECIMEN.RECEIVED_AT, specimen.received?.at?.atUtc())
            .set(SPECIMEN.RECEIVED_BY, specimen.received?.by?.value)
            .set(SPECIMEN.ACCEPTED_AT, specimen.accepted?.at?.atUtc())
            .set(SPECIMEN.ACCEPTED_BY, specimen.accepted?.by?.value)
            .where(SPECIMEN.ID.eq(specimen.id.value))
            .execute()
    }

    private fun all(condition: Condition): List<Specimen> =
        withItems(dsl.selectFrom(SPECIMEN).where(condition).orderBy(SPECIMEN.VISIT_ID, SPECIMEN.POSITION).fetch())

    private fun withItems(records: List<SpecimenRecord>): List<Specimen> {
        if (records.isEmpty()) return emptyList()
        val items =
            dsl
                .selectFrom(SPECIMEN_ITEM)
                .where(SPECIMEN_ITEM.SPECIMEN_ID.`in`(records.map { it.id }))
                .fetch()
                .groupBy({ it.specimenId }, { OrderItemId(it.orderItemId) })
        return records.map { toSpecimen(it, items[it.id].orEmpty()) }
    }

    private fun toSpecimen(
        record: SpecimenRecord,
        items: List<OrderItemId>,
    ): Specimen =
        Specimen(
            id = SpecimenId(record.id),
            siteId = SiteId(record.siteId),
            sampleId = SampleId.stored(record.sampleId),
            visitId = VisitId(record.visitId),
            position = record.position.toInt(),
            tube = checkNotNull(Tube.fromCode(record.tube)),
            items = items,
            status = SpecimenStatus.fromCode(record.status),
            labelled = checkNotNull(step(record.labelledAt, record.labelledBy)),
            collected = step(record.collectedAt, record.collectedBy),
            received = step(record.receivedAt, record.receivedBy),
            accepted = step(record.acceptedAt, record.acceptedBy),
        )

    private fun step(
        at: OffsetDateTime?,
        by: UUID?,
    ): Step? = at?.let { Step(it.toInstant(), by?.let(::UserId)) }
}
