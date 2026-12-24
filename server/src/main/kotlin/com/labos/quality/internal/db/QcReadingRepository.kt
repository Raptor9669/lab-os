package com.labos.quality.internal.db

import com.labos.instruments.AnalyzerId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.quality.internal.db.jooq.Tables.QC_CONTROL_ID
import com.labos.quality.internal.db.jooq.Tables.QC_READING
import com.labos.quality.internal.db.jooq.tables.records.QcControlIdRecord
import com.labos.quality.internal.db.jooq.tables.records.QcReadingRecord
import com.labos.quality.internal.domain.QcControlId
import com.labos.quality.internal.domain.QcReading
import com.labos.quality.internal.domain.ReadingStatus
import com.labos.quality.internal.domain.WaitingFor
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's QC values from analyzers, and which material each control's sample ID is (ADR-123). */
@Repository
internal class QcReadingRepository(
    private val dsl: DSLContext,
) {
    /** Keeps those of [readings] not kept already, and returns them. */
    fun insertNew(readings: List<QcReading>): List<QcReading> {
        val tenant = TenantContext.current().value
        return readings.filter { reading ->
            dsl
                .insertInto(QC_READING)
                .set(QC_READING.ID, reading.id)
                .set(QC_READING.TENANT_ID, tenant)
                .set(QC_READING.ANALYZER_ID, reading.analyzerId.value)
                .set(QC_READING.MESSAGE_ID, reading.messageId)
                .set(QC_READING.RECORD, reading.record)
                .set(QC_READING.RECEIVED_AT, reading.receivedAt.atUtc())
                .set(QC_READING.SAMPLE_ID, reading.sampleId)
                .set(QC_READING.CODE, reading.code)
                .set(QC_READING.VALUE, reading.value)
                .set(QC_READING.UNITS, reading.units)
                .set(QC_READING.STATUS, reading.status.code)
                .set(QC_READING.WAITING_FOR, reading.waitingFor?.code)
                .onConflictDoNothing()
                .execute() == 1
        }
    }

    fun lockAndFind(id: UUID): QcReading? = dsl.selectFrom(QC_READING).where(QC_READING.ID.eq(id)).forUpdate().fetchOne(::toReading)

    /** [analyzer]'s oldest [limit] waiting values, locked until the transaction ends. */
    fun lockWaiting(
        analyzer: AnalyzerId,
        limit: Int,
    ): List<QcReading> =
        dsl
            .selectFrom(QC_READING)
            .where(QC_READING.ANALYZER_ID.eq(analyzer.value), QC_READING.STATUS.eq(ReadingStatus.WAITING.code))
            .orderBy(QC_READING.RECEIVED_AT, QC_READING.MESSAGE_ID, QC_READING.RECORD)
            .limit(limit)
            .forUpdate()
            .fetch(::toReading)

    /** The latest [limit] waiting values, latest first. */
    fun waiting(limit: Int): List<QcReading> =
        dsl
            .selectFrom(QC_READING)
            .where(QC_READING.STATUS.eq(ReadingStatus.WAITING.code))
            .orderBy(QC_READING.RECEIVED_AT.desc(), QC_READING.MESSAGE_ID, QC_READING.RECORD)
            .limit(limit)
            .fetch(::toReading)

    fun countWaiting(analyzer: AnalyzerId): Int =
        dsl.fetchCount(QC_READING, QC_READING.ANALYZER_ID.eq(analyzer.value), QC_READING.STATUS.eq(ReadingStatus.WAITING.code))

    /** What each of these waiting values waits for now. */
    fun wait(readings: Map<UUID, WaitingFor>) {
        readings.entries.groupBy({ it.value }, { it.key }).forEach { (waitingFor, ids) ->
            dsl
                .update(QC_READING)
                .set(QC_READING.WAITING_FOR, waitingFor.code)
                .where(QC_READING.ID.`in`(ids), QC_READING.STATUS.eq(ReadingStatus.WAITING.code))
                .execute()
        }
    }

    /** [ids] are in [run]. */
    fun recorded(
        ids: List<UUID>,
        run: UUID,
    ) {
        dsl
            .update(QC_READING)
            .set(QC_READING.STATUS, ReadingStatus.RECORDED.code)
            .setNull(QC_READING.WAITING_FOR)
            .set(QC_READING.RUN_ID, run)
            .where(QC_READING.ID.`in`(ids), QC_READING.STATUS.eq(ReadingStatus.WAITING.code))
            .execute()
            .also { check(it == ids.size) { "Only waiting values are recorded" } }
    }

    fun dismiss(
        id: UUID,
        reason: String,
        at: Instant,
        by: UserId,
    ) {
        dsl
            .update(QC_READING)
            .set(QC_READING.STATUS, ReadingStatus.DISMISSED.code)
            .set(QC_READING.DISMISSED_AT, at.atUtc())
            .set(QC_READING.DISMISSED_BY, by.value)
            .set(QC_READING.DISMISSAL_REASON, reason)
            .where(QC_READING.ID.eq(id))
            .execute()
    }

    /** The control IDs in use, of [analyzers] when given, by analyzer and sample ID. */
    fun controls(analyzers: Collection<AnalyzerId>? = null): List<QcControlId> =
        dsl
            .selectFrom(QC_CONTROL_ID)
            .where(
                QC_CONTROL_ID.MATERIAL_ID.isNotNull,
                analyzers?.let { ids -> QC_CONTROL_ID.ANALYZER_ID.`in`(ids.map { it.value }) } ?: DSL.noCondition(),
            )
            .orderBy(QC_CONTROL_ID.ANALYZER_ID, QC_CONTROL_ID.SAMPLE_ID)
            .fetch(::toControl)

    fun control(
        analyzer: AnalyzerId,
        sampleId: String,
    ): QcControlId? = controls(listOf(analyzer)).firstOrNull { it.sampleId == sampleId }

    fun setControl(
        analyzer: AnalyzerId,
        sampleId: String,
        material: UUID?,
        at: Instant,
        by: UserId,
    ) {
        dsl
            .insertInto(QC_CONTROL_ID)
            .set(QC_CONTROL_ID.TENANT_ID, TenantContext.current().value)
            .set(QC_CONTROL_ID.ANALYZER_ID, analyzer.value)
            .set(QC_CONTROL_ID.SAMPLE_ID, sampleId)
            .set(QC_CONTROL_ID.MATERIAL_ID, material)
            .set(QC_CONTROL_ID.UPDATED_AT, at.atUtc())
            .set(QC_CONTROL_ID.UPDATED_BY, by.value)
            .onConflict(QC_CONTROL_ID.TENANT_ID, QC_CONTROL_ID.ANALYZER_ID, QC_CONTROL_ID.SAMPLE_ID)
            .doUpdate()
            .set(QC_CONTROL_ID.MATERIAL_ID, material)
            .set(QC_CONTROL_ID.UPDATED_AT, at.atUtc())
            .set(QC_CONTROL_ID.UPDATED_BY, by.value)
            .execute()
    }

    private fun toControl(record: QcControlIdRecord): QcControlId =
        QcControlId(
            AnalyzerId(record.analyzerId),
            record.sampleId,
            checkNotNull(record.materialId) { "A control ID in use has a material" },
            record.updatedAt.toInstant(),
            UserId(record.updatedBy),
        )

    private fun toReading(record: QcReadingRecord): QcReading =
        QcReading(
            id = record.id,
            analyzerId = AnalyzerId(record.analyzerId),
            messageId = record.messageId,
            record = record.record,
            receivedAt = record.receivedAt.toInstant(),
            sampleId = record.sampleId,
            code = record.code,
            value = record.value,
            units = record.units,
            status = ReadingStatus.fromCode(record.status),
            waitingFor = record.waitingFor?.let(WaitingFor::fromCode),
        )
}
