package com.labos.instruments.internal.db

import com.labos.astm.ResultLine
import com.labos.catalog.TestVersionId
import com.labos.connect.protocol.HostQuery
import com.labos.instruments.AnalyzerId
import com.labos.instruments.InstrumentResult
import com.labos.instruments.InstrumentResultId
import com.labos.instruments.internal.db.jooq.Tables.INSTRUMENT_MESSAGE
import com.labos.instruments.internal.db.jooq.Tables.INSTRUMENT_RESULT
import com.labos.instruments.internal.db.jooq.tables.records.InstrumentResultRecord
import com.labos.instruments.internal.domain.Match
import com.labos.instruments.internal.domain.ResultOutcome
import com.labos.orders.OrderItemId
import com.labos.platform.DeviceId
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.specimen.SpecimenId
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue
import java.time.Instant
import java.util.UUID

/** A message an analyzer sent, as its device's agent received it. */
internal class StoredMessage(
    val id: UUID,
    val analyzerId: AnalyzerId,
    val deviceId: DeviceId,
    /** The ID the device sent it with. */
    val deviceMessageId: UUID,
    val receivedAt: Instant,
    val storedAt: Instant,
    val frames: ByteArray,
    val queries: List<HostQuery>,
    val problem: String?,
)

/** A result in an analyzer's message, and what became of it. */
internal data class StoredResult(
    val id: InstrumentResultId,
    val line: ResultLine,
    val match: Match,
)

/** A message with its results, as staff see it. */
internal data class MessageRecord(
    val message: StoredMessage,
    val results: List<StoredResult>,
)

/** A result in the unmatched queue, with the message it came in. */
internal data class UnmatchedResult(
    val result: StoredResult,
    val analyzerId: AnalyzerId,
    val receivedAt: Instant,
)

/** Every message analyzers sent, kept whole, and each result in it (REQ-INST-008). */
@Repository
internal class InstrumentMessageRepository(
    private val dsl: DSLContext,
    private val json: JsonMapper,
) {
    /** Whether [device]'s message [deviceMessageId] is stored already. */
    fun stored(
        device: DeviceId,
        deviceMessageId: UUID,
    ): Boolean =
        dsl.fetchExists(
            INSTRUMENT_MESSAGE,
            INSTRUMENT_MESSAGE.DEVICE_ID.eq(device.value),
            INSTRUMENT_MESSAGE.DEVICE_MESSAGE_ID.eq(deviceMessageId),
        )

    fun insert(
        message: StoredMessage,
        results: List<StoredResult>,
    ) {
        val tenant = TenantContext.current().value
        dsl
            .insertInto(INSTRUMENT_MESSAGE)
            .set(INSTRUMENT_MESSAGE.ID, message.id)
            .set(INSTRUMENT_MESSAGE.TENANT_ID, tenant)
            .set(INSTRUMENT_MESSAGE.ANALYZER_ID, message.analyzerId.value)
            .set(INSTRUMENT_MESSAGE.DEVICE_ID, message.deviceId.value)
            .set(INSTRUMENT_MESSAGE.DEVICE_MESSAGE_ID, message.deviceMessageId)
            .set(INSTRUMENT_MESSAGE.RECEIVED_AT, message.receivedAt.atUtc())
            .set(INSTRUMENT_MESSAGE.STORED_AT, message.storedAt.atUtc())
            .set(INSTRUMENT_MESSAGE.FRAMES, message.frames)
            .set(INSTRUMENT_MESSAGE.QUERIES, JSONB.valueOf(json.writeValueAsString(message.queries)))
            .set(INSTRUMENT_MESSAGE.PROBLEM, message.problem)
            .execute()
        if (results.isEmpty()) return
        val rows =
            results.map { result ->
                val line = result.line
                val match = result.match
                dsl.newRecord(INSTRUMENT_RESULT).apply {
                    id = result.id.value
                    tenantId = tenant
                    messageId = message.id
                    record = line.record
                    sampleId = line.sampleId
                    code = line.test
                    value = line.value
                    units = line.units
                    referenceRange = line.referenceRange
                    flags = line.flags
                    resultStatus = line.status
                    completedAt = line.completedAt
                    instrument = line.instrument
                    qc = line.qc
                    outcome = match.outcome.code
                    mappingId = match.mappingId
                    specimenId = match.specimenId?.value
                    orderItemId = match.test?.orderItemId?.value
                    testVersionId = match.test?.testVersionId?.value
                    parameterCode = match.parameterCode
                }
            }
        dsl.batchInsert(rows).execute()
    }

    /** [analyzer]'s latest [limit] messages, newest first, with their results. */
    fun latest(
        analyzer: AnalyzerId,
        limit: Int,
    ): List<MessageRecord> {
        val messages =
            dsl
                .selectFrom(INSTRUMENT_MESSAGE)
                .where(INSTRUMENT_MESSAGE.ANALYZER_ID.eq(analyzer.value))
                .orderBy(INSTRUMENT_MESSAGE.STORED_AT.desc(), INSTRUMENT_MESSAGE.ID)
                .limit(limit)
                .fetch { record ->
                    StoredMessage(
                        id = record.id,
                        analyzerId = AnalyzerId(record.analyzerId),
                        deviceId = DeviceId(record.deviceId),
                        deviceMessageId = record.deviceMessageId,
                        receivedAt = record.receivedAt.toInstant(),
                        storedAt = record.storedAt.toInstant(),
                        frames = record.frames,
                        queries = json.readValue<List<HostQuery>>(record.queries.data()),
                        problem = record.problem,
                    )
                }
        if (messages.isEmpty()) return emptyList()
        val results =
            dsl
                .selectFrom(INSTRUMENT_RESULT)
                .where(INSTRUMENT_RESULT.MESSAGE_ID.`in`(messages.map { it.id }))
                .orderBy(INSTRUMENT_RESULT.RECORD)
                .fetch()
                .groupBy({ it.messageId }, ::toResult)
        return messages.map { MessageRecord(it, results[it.id].orEmpty()) }
    }

    /** The unmatched queue of [analyzers]: the oldest [limit] results for sample IDs the lab doesn't know. */
    fun unmatched(
        analyzers: Collection<AnalyzerId>,
        limit: Int,
    ): List<UnmatchedResult> =
        dsl
            .select(INSTRUMENT_RESULT.asterisk(), INSTRUMENT_MESSAGE.ANALYZER_ID, INSTRUMENT_MESSAGE.RECEIVED_AT)
            .from(INSTRUMENT_RESULT)
            .join(INSTRUMENT_MESSAGE)
            .on(INSTRUMENT_MESSAGE.TENANT_ID.eq(INSTRUMENT_RESULT.TENANT_ID), INSTRUMENT_MESSAGE.ID.eq(INSTRUMENT_RESULT.MESSAGE_ID))
            .where(
                INSTRUMENT_RESULT.OUTCOME.eq(ResultOutcome.UNMATCHED.code),
                INSTRUMENT_MESSAGE.ANALYZER_ID.`in`(
                    analyzers.map {
                        it.value
                    },
                ),
            )
            .orderBy(INSTRUMENT_MESSAGE.RECEIVED_AT, INSTRUMENT_RESULT.ID)
            .limit(limit)
            .fetch { row ->
                UnmatchedResult(
                    result = toResult(row.into(INSTRUMENT_RESULT)),
                    analyzerId = AnalyzerId(row[INSTRUMENT_MESSAGE.ANALYZER_ID]),
                    receivedAt = row[INSTRUMENT_MESSAGE.RECEIVED_AT].toInstant(),
                )
            }

    /** The received result [id], or null when there is none. */
    fun received(id: InstrumentResultId): InstrumentResult? =
        dsl
            .select(INSTRUMENT_RESULT.asterisk(), INSTRUMENT_MESSAGE.ANALYZER_ID, INSTRUMENT_MESSAGE.RECEIVED_AT)
            .from(INSTRUMENT_RESULT)
            .join(INSTRUMENT_MESSAGE)
            .on(INSTRUMENT_MESSAGE.TENANT_ID.eq(INSTRUMENT_RESULT.TENANT_ID), INSTRUMENT_MESSAGE.ID.eq(INSTRUMENT_RESULT.MESSAGE_ID))
            .where(INSTRUMENT_RESULT.ID.eq(id.value), INSTRUMENT_RESULT.OUTCOME.eq(ResultOutcome.RECEIVED.code))
            .fetchOne { row ->
                val result = row.into(INSTRUMENT_RESULT)
                InstrumentResult(
                    id = InstrumentResultId(result.id),
                    analyzerId = AnalyzerId(row[INSTRUMENT_MESSAGE.ANALYZER_ID]),
                    specimenId = SpecimenId(checkNotNull(result.specimenId)),
                    orderItemId = OrderItemId(checkNotNull(result.orderItemId)),
                    testVersionId = TestVersionId(checkNotNull(result.testVersionId)),
                    parameterCode = checkNotNull(result.parameterCode),
                    value = result.value,
                    units = result.units,
                    referenceRange = result.referenceRange,
                    flags = result.flags,
                    status = result.resultStatus,
                    receivedAt = row[INSTRUMENT_MESSAGE.RECEIVED_AT].toInstant(),
                )
            }

    private fun toResult(record: InstrumentResultRecord): StoredResult =
        StoredResult(
            id = InstrumentResultId(record.id),
            line =
                ResultLine(
                    record = record.record,
                    sampleId = record.sampleId,
                    test = record.code,
                    value = record.value,
                    units = record.units,
                    referenceRange = record.referenceRange,
                    flags = record.flags,
                    status = record.resultStatus,
                    completedAt = record.completedAt,
                    instrument = record.instrument,
                    qc = record.qc,
                ),
            match =
                Match(
                    outcome = ResultOutcome.fromCode(record.outcome),
                    mappingId = record.mappingId,
                    specimenId = record.specimenId?.let(::SpecimenId),
                    parameterCode = record.parameterCode,
                ),
        )
}
