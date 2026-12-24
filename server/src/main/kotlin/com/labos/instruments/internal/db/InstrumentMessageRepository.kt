package com.labos.instruments.internal.db

import com.labos.astm.ResultLine
import com.labos.catalog.TestVersionId
import com.labos.connect.protocol.HostQuery
import com.labos.instruments.AnalyzerId
import com.labos.instruments.InstrumentResult
import com.labos.instruments.InstrumentResultId
import com.labos.instruments.QcMeasurement
import com.labos.instruments.internal.db.jooq.Tables.INSTRUMENT_MESSAGE
import com.labos.instruments.internal.db.jooq.Tables.INSTRUMENT_RESULT
import com.labos.instruments.internal.db.jooq.Tables.TEST_MAPPING
import com.labos.instruments.internal.db.jooq.tables.records.InstrumentResultRecord
import com.labos.instruments.internal.domain.Match
import com.labos.instruments.internal.domain.ResultOutcome
import com.labos.orders.OrderItemId
import com.labos.platform.DeviceId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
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
    /** How staff resolved it, once it left the unmatched queue that way. */
    val resolution: Resolution? = null,
    /** When its value was withdrawn from the test it had matched, and it came back to the queue (ADR-144). */
    val takenBackAt: Instant? = null,
)

/**
 * How a result left the unmatched queue (REQ-INST-011): when, by whom, or by the system when its sample
 * was accepted (ADR-092), and why if staff dismissed it.
 */
internal data class Resolution(
    val at: Instant,
    val by: UserId?,
    val note: String?,
)

/** A message with its results, as staff see it. */
internal data class MessageRecord(
    val message: StoredMessage,
    val results: List<StoredResult>,
)

/** A result, with the analyzer and time of the message it came in. */
internal data class ResultInMessage(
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
    ): List<ResultInMessage> =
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
                ResultInMessage(
                    result = toResult(row.into(INSTRUMENT_RESULT)),
                    analyzerId = AnalyzerId(row[INSTRUMENT_MESSAGE.ANALYZER_ID]),
                    receivedAt = row[INSTRUMENT_MESSAGE.RECEIVED_AT].toInstant(),
                )
            }

    /** Result [id] with its message, locked until the transaction ends, or null when the lab has none. */
    fun lockAndFind(id: InstrumentResultId): ResultInMessage? = withMessage(id, lock = true)

    /** Result [id] with its message, or null when the lab has none. */
    fun find(id: InstrumentResultId): ResultInMessage? = withMessage(id, lock = false)

    /** The unmatched results for [sampleId], locked until the transaction ends, the oldest first. */
    fun lockUnmatched(sampleId: String): List<ResultInMessage> =
        dsl
            .select(INSTRUMENT_RESULT.asterisk(), INSTRUMENT_MESSAGE.ANALYZER_ID, INSTRUMENT_MESSAGE.RECEIVED_AT)
            .from(INSTRUMENT_RESULT)
            .join(INSTRUMENT_MESSAGE)
            .on(INSTRUMENT_MESSAGE.TENANT_ID.eq(INSTRUMENT_RESULT.TENANT_ID), INSTRUMENT_MESSAGE.ID.eq(INSTRUMENT_RESULT.MESSAGE_ID))
            .where(
                INSTRUMENT_RESULT.SAMPLE_ID.eq(sampleId),
                INSTRUMENT_RESULT.OUTCOME.eq(ResultOutcome.UNMATCHED.code),
                // One taken back from this very sample's test waits for staff to say whose it is (ADR-144).
                INSTRUMENT_RESULT.TAKEN_BACK_AT.isNull,
            )
            .orderBy(INSTRUMENT_MESSAGE.RECEIVED_AT, INSTRUMENT_RESULT.RECORD, INSTRUMENT_RESULT.ID)
            .forUpdate()
            .of(INSTRUMENT_RESULT)
            .fetch { row ->
                ResultInMessage(
                    result = toResult(row.into(INSTRUMENT_RESULT)),
                    analyzerId = AnalyzerId(row[INSTRUMENT_MESSAGE.ANALYZER_ID]),
                    receivedAt = row[INSTRUMENT_MESSAGE.RECEIVED_AT].toInstant(),
                )
            }

    /**
     * Records [match] for the unmatched result [id], as [by] assigned it to its sample at [at]
     * (REQ-INST-011), or as the system attached it once its sample was accepted when [by] is null (ADR-092).
     */
    fun resolve(
        id: InstrumentResultId,
        match: Match,
        at: Instant,
        by: UserId?,
    ) {
        val test = checkNotNull(match.test) { "An assigned result matched a test" }
        dsl
            .update(INSTRUMENT_RESULT)
            .set(INSTRUMENT_RESULT.OUTCOME, match.outcome.code)
            .set(INSTRUMENT_RESULT.MAPPING_ID, match.mappingId)
            .set(INSTRUMENT_RESULT.SPECIMEN_ID, match.specimenId?.value)
            .set(INSTRUMENT_RESULT.ORDER_ITEM_ID, test.orderItemId.value)
            .set(INSTRUMENT_RESULT.TEST_VERSION_ID, test.testVersionId.value)
            .set(INSTRUMENT_RESULT.PARAMETER_CODE, match.parameterCode)
            .set(INSTRUMENT_RESULT.RESOLVED_AT, at.atUtc())
            .set(INSTRUMENT_RESULT.RESOLVED_BY, by?.value)
            .where(INSTRUMENT_RESULT.ID.eq(id.value), INSTRUMENT_RESULT.OUTCOME.eq(ResultOutcome.UNMATCHED.code))
            .execute()
            .also { check(it == 1) { "Only a locked unmatched result is assigned" } }
    }

    /**
     * Puts those of [ids] that are received results back in the unmatched queue at [at] (ADR-144), and
     * says which they were. What it was matched with, and who assigned it, is in the audit trail.
     */
    fun takeBack(
        ids: Set<InstrumentResultId>,
        at: Instant,
    ): List<ResultInMessage> {
        if (ids.isEmpty()) return emptyList()
        val back =
            dsl
                .update(INSTRUMENT_RESULT)
                .set(INSTRUMENT_RESULT.OUTCOME, ResultOutcome.UNMATCHED.code)
                .setNull(INSTRUMENT_RESULT.MAPPING_ID)
                .setNull(INSTRUMENT_RESULT.SPECIMEN_ID)
                .setNull(INSTRUMENT_RESULT.ORDER_ITEM_ID)
                .setNull(INSTRUMENT_RESULT.TEST_VERSION_ID)
                .setNull(INSTRUMENT_RESULT.PARAMETER_CODE)
                .setNull(INSTRUMENT_RESULT.RESOLVED_AT)
                .setNull(INSTRUMENT_RESULT.RESOLVED_BY)
                .set(INSTRUMENT_RESULT.TAKEN_BACK_AT, at.atUtc())
                .where(INSTRUMENT_RESULT.ID.`in`(ids.map { it.value }), INSTRUMENT_RESULT.OUTCOME.eq(ResultOutcome.RECEIVED.code))
                .returning(INSTRUMENT_RESULT.ID)
                .fetch(INSTRUMENT_RESULT.ID)
        return back.map { checkNotNull(find(InstrumentResultId(it))) }
    }

    /** Dismisses the unmatched result [id], as [by] did at [at], for [note] (REQ-INST-011). */
    fun dismiss(
        id: InstrumentResultId,
        note: String,
        at: Instant,
        by: UserId,
    ) {
        dsl
            .update(INSTRUMENT_RESULT)
            .set(INSTRUMENT_RESULT.OUTCOME, ResultOutcome.DISMISSED.code)
            .set(INSTRUMENT_RESULT.RESOLVED_AT, at.atUtc())
            .set(INSTRUMENT_RESULT.RESOLVED_BY, by.value)
            .set(INSTRUMENT_RESULT.RESOLUTION_NOTE, note)
            .where(INSTRUMENT_RESULT.ID.eq(id.value), INSTRUMENT_RESULT.OUTCOME.eq(ResultOutcome.UNMATCHED.code))
            .execute()
            .also { check(it == 1) { "Only a locked unmatched result is dismissed" } }
    }

    /** The received result [id], or null when there is none. */
    fun received(id: InstrumentResultId): InstrumentResult? = received(listOf(id))[id]

    /** Those of [ids] that are received results, by ID. */
    fun received(ids: Collection<InstrumentResultId>): Map<InstrumentResultId, InstrumentResult> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(
                    INSTRUMENT_RESULT.asterisk(),
                    INSTRUMENT_MESSAGE.ANALYZER_ID,
                    INSTRUMENT_MESSAGE.RECEIVED_AT,
                    TEST_MAPPING.UNIT_WHEN_NONE,
                    TEST_MAPPING.UNIT,
                    TEST_MAPPING.UNIT_SPELLINGS,
                ).from(INSTRUMENT_RESULT)
                .join(INSTRUMENT_MESSAGE)
                .on(INSTRUMENT_MESSAGE.TENANT_ID.eq(INSTRUMENT_RESULT.TENANT_ID), INSTRUMENT_MESSAGE.ID.eq(INSTRUMENT_RESULT.MESSAGE_ID))
                .leftJoin(TEST_MAPPING)
                .on(TEST_MAPPING.TENANT_ID.eq(INSTRUMENT_RESULT.TENANT_ID), TEST_MAPPING.ID.eq(INSTRUMENT_RESULT.MAPPING_ID))
                .where(INSTRUMENT_RESULT.ID.`in`(ids.map { it.value }), INSTRUMENT_RESULT.OUTCOME.eq(ResultOutcome.RECEIVED.code))
                .fetch { row ->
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
                        assumedUnit =
                            if (result.units.isBlank()) {
                                row[TEST_MAPPING.UNIT_WHEN_NONE]
                            } else {
                                row[TEST_MAPPING.UNIT]?.takeIf { result.units.trim() in row[TEST_MAPPING.UNIT_SPELLINGS] }
                            },
                        referenceRange = result.referenceRange,
                        flags = result.flags,
                        status = result.resultStatus,
                        receivedAt = row[INSTRUMENT_MESSAGE.RECEIVED_AT].toInstant(),
                    )
                }.associateBy { it.id }
        }

    /** The quality-control values of message [message], in its order. */
    fun qc(message: UUID): List<QcMeasurement> =
        dsl
            .select(INSTRUMENT_RESULT.asterisk(), INSTRUMENT_MESSAGE.RECEIVED_AT)
            .from(INSTRUMENT_RESULT)
            .join(INSTRUMENT_MESSAGE)
            .on(INSTRUMENT_MESSAGE.TENANT_ID.eq(INSTRUMENT_RESULT.TENANT_ID), INSTRUMENT_MESSAGE.ID.eq(INSTRUMENT_RESULT.MESSAGE_ID))
            .where(INSTRUMENT_RESULT.MESSAGE_ID.eq(message), INSTRUMENT_RESULT.OUTCOME.eq(ResultOutcome.QUALITY_CONTROL.code))
            .orderBy(INSTRUMENT_RESULT.RECORD)
            .fetch { row ->
                val result = row.into(INSTRUMENT_RESULT)
                QcMeasurement(
                    id = InstrumentResultId(result.id),
                    record = result.record,
                    sampleId = result.sampleId,
                    code = result.code,
                    value = result.value,
                    units = result.units,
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
            resolution =
                record.resolvedAt?.let {
                    Resolution(it.toInstant(), record.resolvedBy?.let(::UserId), record.resolutionNote)
                },
            takenBackAt = record.takenBackAt?.toInstant(),
        )

    private fun withMessage(
        id: InstrumentResultId,
        lock: Boolean,
    ): ResultInMessage? {
        val query =
            dsl
                .select(INSTRUMENT_RESULT.asterisk(), INSTRUMENT_MESSAGE.ANALYZER_ID, INSTRUMENT_MESSAGE.RECEIVED_AT)
                .from(INSTRUMENT_RESULT)
                .join(INSTRUMENT_MESSAGE)
                .on(INSTRUMENT_MESSAGE.TENANT_ID.eq(INSTRUMENT_RESULT.TENANT_ID), INSTRUMENT_MESSAGE.ID.eq(INSTRUMENT_RESULT.MESSAGE_ID))
                .where(INSTRUMENT_RESULT.ID.eq(id.value))
        val row = (if (lock) query.forUpdate().of(INSTRUMENT_RESULT) else query).fetchOne() ?: return null
        return ResultInMessage(
            result = toResult(row.into(INSTRUMENT_RESULT)),
            analyzerId = AnalyzerId(row[INSTRUMENT_MESSAGE.ANALYZER_ID]),
            receivedAt = row[INSTRUMENT_MESSAGE.RECEIVED_AT].toInstant(),
        )
    }
}
