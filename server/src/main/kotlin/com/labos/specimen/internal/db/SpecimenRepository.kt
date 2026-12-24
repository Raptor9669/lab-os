package com.labos.specimen.internal.db

import com.labos.catalog.CollectionTiming
import com.labos.catalog.SampleTemperature
import com.labos.catalog.Tube
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.specimen.SampleRemark
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.db.jooq.Tables.DISPOSAL
import com.labos.specimen.internal.db.jooq.Tables.REJECTION
import com.labos.specimen.internal.db.jooq.Tables.SPECIMEN_ITEM
import com.labos.specimen.internal.db.jooq.Tables.STORAGE
import com.labos.specimen.internal.db.jooq.Tables.STORAGE_RACK
import com.labos.specimen.internal.db.jooq.tables.records.RejectionRecord
import com.labos.specimen.internal.db.jooq.tables.records.SpecimenRecord
import com.labos.specimen.internal.domain.Disposal
import com.labos.specimen.internal.domain.EntryMode
import com.labos.specimen.internal.domain.Position
import com.labos.specimen.internal.domain.RackId
import com.labos.specimen.internal.domain.RackRef
import com.labos.specimen.internal.domain.RecollectionMessage
import com.labos.specimen.internal.domain.RecollectionStatus
import com.labos.specimen.internal.domain.Rejection
import com.labos.specimen.internal.domain.RejectionReason
import com.labos.specimen.internal.domain.SampleId
import com.labos.specimen.internal.domain.SampleRef
import com.labos.specimen.internal.domain.Sending
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.SpecimenStatus
import com.labos.specimen.internal.domain.Step
import com.labos.specimen.internal.domain.Storage
import com.labos.specimen.internal.domain.WasteCategory
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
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

    /** The place after [visit]'s last sample; call it under [lockVisit], so two samples never take one place. */
    fun nextPosition(visit: VisitId): Int =
        (dsl.select(DSL.max(SPECIMEN.POSITION)).from(SPECIMEN).where(SPECIMEN.VISIT_ID.eq(visit.value)).fetchOne(0, Int::class.java) ?: 0) +
            1

    fun insert(specimens: List<Specimen>) {
        val tenant = TenantContext.current().value
        insertRecords(specimens)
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

    /** Puts [item], a test added to the visit, on [specimen], held by the caller (ADR-112). */
    fun addItem(
        specimen: SpecimenId,
        item: OrderItemId,
    ) {
        dsl
            .insertInto(SPECIMEN_ITEM)
            .set(SPECIMEN_ITEM.TENANT_ID, TenantContext.current().value)
            .set(SPECIMEN_ITEM.SPECIMEN_ID, specimen.value)
            .set(SPECIMEN_ITEM.ORDER_ITEM_ID, item.value)
            .execute()
    }

    /**
     * Records [aliquot], which takes its tests from the sample it is poured from: they move to it, so
     * each is carried by one of the samples the lab tests (ADR-065).
     */
    fun insertAliquot(aliquot: Specimen) {
        val from = checkNotNull(aliquot.aliquotOf) { "An aliquot is poured from a sample" }
        insertRecords(listOf(aliquot))
        val moved =
            dsl
                .update(SPECIMEN_ITEM)
                .set(SPECIMEN_ITEM.SPECIMEN_ID, aliquot.id.value)
                .where(SPECIMEN_ITEM.SPECIMEN_ID.eq(from.id.value), SPECIMEN_ITEM.ORDER_ITEM_ID.`in`(aliquot.items.map { it.value }))
                .execute()
        check(moved == aliquot.items.size) { "An aliquot takes tests its sample carries" }
    }

    private fun insertRecords(specimens: List<Specimen>) {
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
                        collectionMoment = it.timing?.moment?.code
                        collectionMinutes = it.timing?.minutesAfter
                        status = it.status.code
                        labelledAt = it.labelled.at.atUtc()
                        labelledBy = it.labelled.by?.value
                        collectedAt = it.collected?.at?.atUtc()
                        collectedBy = it.collected?.by?.value
                        sentAt = it.sending?.sent?.at?.atUtc()
                        sentBy = it.sending?.sent?.by?.value
                        sentTemperature = it.sending?.temperature?.code
                        receivedAt = it.received?.at?.atUtc()
                        receivedBy = it.received?.by?.value
                        acceptedAt = it.accepted?.at?.atUtc()
                        acceptedBy = it.accepted?.by?.value
                        acceptedRemarks = it.remarks.map { remark -> remark.code }.toTypedArray()
                        aliquotOf = it.aliquotOf?.id?.value
                        entryMode = it.entryMode.code
                        recordedAt = it.recordedAt?.atUtc()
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

    /** The samples at [site] labelled [since] that are at one of [statuses], the longest there first, at most [limit]. */
    fun withStatus(
        statuses: Set<SpecimenStatus>,
        site: SiteId,
        since: Instant,
        limit: Int,
    ): List<Specimen> =
        withItems(
            dsl
                .selectFrom(SPECIMEN)
                .where(
                    SPECIMEN.SITE_ID.eq(site.value),
                    SPECIMEN.STATUS.`in`(
                        statuses.map {
                            it.code
                        },
                    ),
                    SPECIMEN.LABELLED_AT.ge(since.atUtc()),
                )
                .orderBy(DSL.coalesce(SPECIMEN.RECEIVED_AT, SPECIMEN.COLLECTED_AT, SPECIMEN.LABELLED_AT), SPECIMEN.ID)
                .limit(limit)
                .fetch(),
        )

    /** The rejected samples at [sites] whose recollection task is open, the oldest rejection first, at most [limit]. */
    fun toRecollect(
        sites: Collection<SiteId>,
        limit: Int,
    ): List<Specimen> =
        withItems(
            dsl
                .select(SPECIMEN.asterisk())
                .from(SPECIMEN)
                .join(REJECTION)
                .on(REJECTION.TENANT_ID.eq(SPECIMEN.TENANT_ID), REJECTION.SPECIMEN_ID.eq(SPECIMEN.ID))
                .where(SPECIMEN.SITE_ID.`in`(sites.map { it.value }), REJECTION.TASK_STATUS.eq(RecollectionStatus.OPEN.code))
                .orderBy(REJECTION.REJECTED_AT, SPECIMEN.ID)
                .limit(limit)
                .fetchInto(SPECIMEN),
        )

    /** Records [specimen]'s status and steps as they now are; the steps already recorded never change. */
    fun update(specimen: Specimen) {
        dsl
            .update(SPECIMEN)
            .set(SPECIMEN.STATUS, specimen.status.code)
            .set(SPECIMEN.COLLECTED_AT, specimen.collected?.at?.atUtc())
            .set(SPECIMEN.COLLECTED_BY, specimen.collected?.by?.value)
            .set(SPECIMEN.SENT_AT, specimen.sending?.sent?.at?.atUtc())
            .set(SPECIMEN.SENT_BY, specimen.sending?.sent?.by?.value)
            .set(SPECIMEN.SENT_TEMPERATURE, specimen.sending?.temperature?.code)
            .set(SPECIMEN.RECEIVED_AT, specimen.received?.at?.atUtc())
            .set(SPECIMEN.RECEIVED_BY, specimen.received?.by?.value)
            .set(SPECIMEN.ACCEPTED_AT, specimen.accepted?.at?.atUtc())
            .set(SPECIMEN.ACCEPTED_BY, specimen.accepted?.by?.value)
            .set(SPECIMEN.ACCEPTED_REMARKS, specimen.remarks.map { it.code }.toTypedArray())
            .where(SPECIMEN.ID.eq(specimen.id.value))
            .execute()
    }

    private fun all(condition: Condition): List<Specimen> =
        withItems(dsl.selectFrom(SPECIMEN).where(condition).orderBy(SPECIMEN.VISIT_ID, SPECIMEN.POSITION).fetch())

    private fun withItems(records: List<SpecimenRecord>): List<Specimen> {
        if (records.isEmpty()) return emptyList()
        val ids = records.map { it.id }
        val items =
            dsl
                .selectFrom(SPECIMEN_ITEM)
                .where(SPECIMEN_ITEM.SPECIMEN_ID.`in`(ids))
                .fetch()
                .groupBy({ it.specimenId }, { OrderItemId(it.orderItemId) })
        // The rejections of these samples, and of the samples these recollect.
        val rejections = dsl.selectFrom(REJECTION).where(REJECTION.SPECIMEN_ID.`in`(ids).or(REJECTION.RECOLLECTED_AS.`in`(ids))).fetch()
        // The aliquots poured from these samples, in the order poured.
        val poured =
            dsl
                .select(SPECIMEN.ID, SPECIMEN.SAMPLE_ID, SPECIMEN.ALIQUOT_OF)
                .from(SPECIMEN)
                .where(SPECIMEN.ALIQUOT_OF.`in`(ids))
                .orderBy(SPECIMEN.LABELLED_AT, SPECIMEN.POSITION)
                .fetch()
                .groupBy({ it.value3() }, { SampleRef(SpecimenId(it.value1()), SampleId.stored(it.value2())) })
        val named =
            sampleIds(rejections.flatMap { listOfNotNull(it.specimenId, it.recollectedAs) } + records.mapNotNull { it.aliquotOf })
        val rejected = rejections.associateBy { it.specimenId }
        val recollecting = rejections.filter { it.recollectedAs != null }.associateBy { it.recollectedAs }
        val stored = storage(ids)
        val disposed = disposals(ids)
        return records.map { record ->
            toSpecimen(record, items[record.id].orEmpty()).copy(
                rejection = rejected[record.id]?.let { toRejection(it, named) },
                recollectionOf = recollecting[record.id]?.let { ref(it.specimenId, named) },
                storage = stored[record.id],
                disposal = disposed[record.id],
                aliquotOf = record.aliquotOf?.let { ref(it, named) },
                aliquots = poured[record.id].orEmpty(),
            )
        }
    }

    /** Where those of [ids] that are stored are. */
    private fun storage(ids: Collection<UUID>): Map<UUID, Storage> =
        dsl
            .select(STORAGE.SPECIMEN_ID, STORAGE.RACK_ID, STORAGE_RACK.NAME, STORAGE.POSITION, STORAGE.STORED_AT, STORAGE.STORED_BY)
            .from(STORAGE)
            .join(STORAGE_RACK)
            .on(STORAGE_RACK.TENANT_ID.eq(STORAGE.TENANT_ID), STORAGE_RACK.ID.eq(STORAGE.RACK_ID))
            .where(STORAGE.SPECIMEN_ID.`in`(ids), STORAGE.FREED_AT.isNull)
            .fetchMap({ it.value1() }) { record ->
                Storage(
                    rack = RackRef(RackId(record.value2()), record.value3()),
                    position = checkNotNull(Position.parse(record.value4())),
                    stored = checkNotNull(step(record.value5(), record.value6())),
                )
            }

    private fun disposals(ids: Collection<UUID>): Map<UUID, Disposal> =
        dsl
            .selectFrom(DISPOSAL)
            .where(DISPOSAL.SPECIMEN_ID.`in`(ids))
            .fetchMap({ it.specimenId }) {
                Disposal(WasteCategory.fromCode(it.category), checkNotNull(step(it.disposedAt, it.disposedBy)))
            }

    private fun sampleIds(ids: Collection<UUID>): Map<UUID, SampleId> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(SPECIMEN.ID, SPECIMEN.SAMPLE_ID)
                .from(SPECIMEN)
                .where(SPECIMEN.ID.`in`(ids.toSet()))
                .fetchMap({ it.value1() }, { SampleId.stored(it.value2()) })
        }

    private fun ref(
        id: UUID,
        named: Map<UUID, SampleId>,
    ): SampleRef = SampleRef(SpecimenId(id), named.getValue(id))

    private fun toRejection(
        record: RejectionRecord,
        named: Map<UUID, SampleId>,
    ): Rejection =
        Rejection(
            specimenId = SpecimenId(record.specimenId),
            reason = RejectionReason.fromCode(record.reason),
            note = record.note,
            rejected = checkNotNull(step(record.rejectedAt, record.rejectedBy)),
            task = RecollectionStatus.fromCode(record.taskStatus),
            recollectedAs = record.recollectedAs?.let { ref(it, named) },
            closingNote = record.closingNote,
            settled = step(record.settledAt, record.settledBy),
            message =
                record.messageChannel?.let { channel ->
                    RecollectionMessage(channel, checkNotNull(record.messageId), checkNotNull(step(record.messagedAt, record.messagedBy)))
                },
        )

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
            timing = CollectionTiming.stored(record.collectionMoment, record.collectionMinutes),
            items = items,
            status = SpecimenStatus.fromCode(record.status),
            labelled = checkNotNull(step(record.labelledAt, record.labelledBy)),
            collected = step(record.collectedAt, record.collectedBy),
            sending =
                step(record.sentAt, record.sentBy)?.let { sent ->
                    Sending(sent, checkNotNull(record.sentTemperature?.let(SampleTemperature::fromCode)))
                },
            received = step(record.receivedAt, record.receivedBy),
            accepted = step(record.acceptedAt, record.acceptedBy),
            remarks = record.acceptedRemarks.orEmpty().filterNotNull().map(SampleRemark::fromCode),
            entryMode = EntryMode.fromCode(record.entryMode),
            recordedAt = record.recordedAt?.toInstant(),
        )

    private fun step(
        at: OffsetDateTime?,
        by: UUID?,
    ): Step? = at?.let { Step(it.toInstant(), by?.let(::UserId)) }
}
