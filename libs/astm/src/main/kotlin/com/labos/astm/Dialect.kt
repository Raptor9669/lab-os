package com.labos.astm

import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Where an analyzer model puts what Lab Connect reads and writes (guide §11.5, ADR-043): data, not
 * code, kept in `dialects.json`. Field numbers count from 1, as LIS02-A2 does.
 */
data class Dialect(
    val code: String,
    val name: String,
    /** The order record's specimen ID. */
    val sampleId: FieldPosition,
    /** The order record's action code, and the codes that mark a quality-control sample. */
    val actionCode: Int,
    val qcActionCodes: Set<String>,
    /** The query record's sample ID, in its starting range. */
    val querySampleId: FieldPosition,
    /** The test code in a universal test ID: of a result record, and of each test the host orders. */
    val testCode: FieldPosition,
    /** The order record's field the host lists the tests to run in, one repeat each. */
    val orderTests: Int,
    /** The result record's fields. */
    val value: Int,
    val units: Int,
    val referenceRange: Int,
    val flags: Int,
    val status: Int,
    val completedAt: Int,
    val instrument: Int,
)

/** A result record as a dialect reads it: every value as its exact text, escapes undone. */
data class ResultLine(
    /** The record's place in the message, counted from 1. */
    val record: Int,
    /** The sample ID of the order record before it; empty when there was none. */
    val sampleId: String,
    val test: String,
    val value: String,
    val units: String,
    val referenceRange: String,
    val flags: String,
    val status: String,
    val completedAt: String,
    val instrument: String,
    /** Whether the order record marks the sample as quality control. */
    val qc: Boolean,
)

/** A host query: the instrument asks for the tests of [sampleId]. */
data class QueryLine(
    val record: Int,
    val sampleId: String,
)

/** What a message says, read with a dialect. */
data class Reading(
    val results: List<ResultLine>,
    val queries: List<QueryLine>,
)

/** A sample the host knows, and the analyzer's codes for the tests to run on it. */
data class SampleOrder(
    val sampleId: String,
    val tests: List<String>,
)

/** Reads [message]'s results and host queries. A result record with no order record before it has no sample ID. */
fun Dialect.read(message: AstmMessage): Reading {
    val results = mutableListOf<ResultLine>()
    val queries = mutableListOf<QueryLine>()
    var order: Record? = null
    message.records.forEachIndexed { index, record ->
        when (record.type) {
            'H', 'P', 'L' -> order = null
            'O' -> order = record
            'R' -> results += result(index + 1, order, record)
            'Q' -> queries += QueryLine(index + 1, record.at(querySampleId))
        }
    }
    return Reading(results, queries)
}

/**
 * The host's answer to a host query, as records without their CR: a header, then a patient and an
 * order record for each of [orders], and a terminator; or, when the host knows none of the samples
 * asked about, a header and a terminator that says it has no information (LIS02-A2).
 */
fun Dialect.answer(
    orders: List<SampleOrder>,
    at: LocalDateTime,
    writer: RecordWriter = RecordWriter(),
): List<String> {
    val header =
        writer.header(
            mapOf(
                SENDER to FieldValue.of(HOST_NAME),
                PROCESSING_ID to FieldValue.of("P"),
                VERSION to FieldValue.of("LIS2-A2"),
                MESSAGE_TIME to FieldValue.of(at.format(TIMESTAMP)),
            ),
        )
    val body =
        orders.flatMapIndexed { index, order ->
            listOf(
                writer.record('P', mapOf(SEQUENCE to FieldValue.of("${index + 1}"))),
                writer.record('O', orderFields(order)),
            )
        }
    val termination = if (orders.isEmpty()) NO_INFORMATION else NORMAL
    return listOf(header) + body + writer.record('L', mapOf(SEQUENCE to FieldValue.of("1"), TERMINATION to FieldValue.of(termination)))
}

private fun Dialect.result(
    record: Int,
    order: Record?,
    result: Record,
) = ResultLine(
    record = record,
    sampleId = order?.at(sampleId).orEmpty(),
    test = result.at(testCode),
    value = result.text(value),
    units = result.text(units),
    referenceRange = result.text(referenceRange),
    flags = result.text(flags),
    status = result.text(status),
    completedAt = result.text(completedAt),
    instrument = result.text(instrument),
    qc = order != null && order.text(actionCode) in qcActionCodes,
)

private fun Dialect.orderFields(order: SampleOrder): Map<Int, FieldValue> {
    val tests = order.tests.map { code -> List(testCode.component) { index -> if (index == testCode.component - 1) code else "" } }
    return mapOf(
        SEQUENCE to FieldValue.of("1"),
        sampleId.field to
            FieldValue.components(*Array(sampleId.component) { index -> if (index == sampleId.component - 1) order.sampleId else "" }),
        orderTests to FieldValue.repeats(tests.ifEmpty { listOf(listOf("")) }),
        PRIORITY to FieldValue.of("R"),
        actionCode to FieldValue.of(NEW_ORDER),
        REPORT_TYPE to FieldValue.of("O"),
    )
}

/** The dialects Lab Connect knows, from `dialects.json`, by code. */
object Dialects {
    private val all: Map<String, Dialect> =
        checkNotNull(Dialects::class.java.getResourceAsStream("dialects.json")) { "dialects.json is missing" }
            .use { JsonMapper.builder().addModule(KotlinModule.Builder().build()).build().readValue<List<Dialect>>(it) }
            .associateBy { it.code }

    /** The dialect with [code], or null when there is none. */
    fun find(code: String): Dialect? = all[code]

    /** Every dialect, by code. */
    val codes: Set<String> get() = all.keys
}

private const val HOST_NAME = "Lab Connect"
private const val SEQUENCE = 2
private const val SENDER = 5
private const val PROCESSING_ID = 12
private const val VERSION = 13
private const val MESSAGE_TIME = 14
private const val PRIORITY = 6
private const val REPORT_TYPE = 26
private const val TERMINATION = 3
private const val NEW_ORDER = "N"
private const val NORMAL = "N"
private const val NO_INFORMATION = "I"
private val TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
