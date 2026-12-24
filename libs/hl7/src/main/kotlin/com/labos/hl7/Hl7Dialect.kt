package com.labos.hl7

import com.fasterxml.jackson.annotation.JsonInclude
import com.labos.astm.Reading
import com.labos.astm.ResultLine
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue

/** Where a value is: a field of a segment and a component of it, both counted from 1 as HL7 does. */
data class Hl7Position(
    val segment: String,
    val field: Int,
    val component: Int,
)

/**
 * How the host sends the tests of a sample to an analyzer that asks for them, as IHE's LAW profile
 * has it (ADR-134): [codingSystem] names the analyzer's own test codes in OBR-4.
 */
data class Hl7Orders(
    val codingSystem: String,
)

/**
 * Where an analyzer model puts what Lab Connect reads from its HL7 v2 results (guide §11.5,
 * ADR-125): data, not code, kept in `dialects.json`.
 */
data class Hl7Dialect(
    val code: String,
    val name: String,
    /** The sample's ID, in the order (OBR), the specimen (SPM) or its container (SAC). */
    val sampleId: Hl7Position,
    /** The specimen's role (HL7 table 0369), and the roles that mark a quality-control sample; without a role none is marked. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val role: Hl7Position? = null,
    val controlRoles: Set<String>,
    val testCode: Hl7Position,
    val units: Hl7Position,
    val instrument: Hl7Position,
    /** The observation's (OBX) fields. */
    val value: Int,
    val referenceRange: Int,
    val flags: Int,
    val status: Int,
    val completedAt: Int,
    /** How it is told a sample's tests; null when Lab Connect doesn't answer its queries. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val orders: Hl7Orders? = null,
)

/**
 * Reads [message]'s results, each value as its exact text. The specimen of an order follows it in
 * an ORU message and comes before it in an OUL one, as the standard has them. An observation of the
 * specimen itself, such as its volume, and an encapsulated one, such as a histogram's picture, aren't
 * results; the message is kept whole, so they aren't lost.
 */
fun Hl7Dialect.read(message: Hl7Message): Reading {
    val orders = mutableListOf(Order(null))
    var specimen: Hl7Segment? = null
    var container: Hl7Segment? = null
    var ofSpecimen = false
    message.segments.forEachIndexed { index, segment ->
        when (segment.name) {
            "PID" -> {
                specimen = null
                container = null
                ofSpecimen = false
                orders += Order(null)
            }

            "SPM" -> {
                specimen = segment
                container = null
                ofSpecimen = true
                if (!message.specimenFirst && orders.last().specimen == null) orders.last().specimen = segment
            }

            "SAC" -> {
                container = segment
            }

            "OBR" -> {
                ofSpecimen = false
                orders += Order(segment, specimen.takeIf { message.specimenFirst }, container.takeIf { message.specimenFirst })
            }

            "OBX" -> {
                if (!ofSpecimen && segment.at(VALUE_TYPE, 1) !in NOT_RESULTS) orders.last().observations += index + 1 to segment
            }
        }
    }
    val results = orders.flatMap { order -> order.observations.map { (record, observation) -> result(record, order, observation) } }
    return Reading(results, emptyList())
}

private class Order(
    val order: Hl7Segment?,
    var specimen: Hl7Segment? = null,
    val container: Hl7Segment? = null,
) {
    val observations = mutableListOf<Pair<Int, Hl7Segment>>()

    fun at(position: Hl7Position?): String =
        when (position?.segment) {
            "OBR" -> order?.at(position.field, position.component)
            "SPM" -> specimen?.at(position.field, position.component)
            "SAC" -> container?.at(position.field, position.component)
            else -> null
        }.orEmpty().takeUnless { it == Hl7Message.NULL }.orEmpty()
}

private fun Hl7Dialect.result(
    record: Int,
    order: Order,
    observation: Hl7Segment,
) = ResultLine(
    record = record,
    sampleId = order.at(sampleId),
    test = observation.at(testCode.field, testCode.component),
    value =
        when (observation.at(VALUE_TYPE, 1)) {
            // A structured number, such as >^100: the comparator and the numbers, as they are written.
            "SN" -> (1..STRUCTURED_PARTS).joinToString("") { observation.at(value, it) }

            in CODED -> observation.at(value, 1)

            else -> observation.text(value)
        },
    units = observation.at(units.field, units.component),
    referenceRange = observation.text(referenceRange),
    flags = observation.text(flags),
    status = observation.text(status),
    completedAt = observation.text(completedAt),
    instrument = observation.at(instrument.field, instrument.component),
    qc = order.at(role) in controlRoles,
)

/** The HL7 v2 dialects Lab Connect knows, from `dialects.json`, by code. */
object Hl7Dialects {
    private val all: Map<String, Hl7Dialect> =
        checkNotNull(Hl7Dialects::class.java.getResourceAsStream("dialects.json")) { "dialects.json is missing" }
            .use { JsonMapper.builder().addModule(KotlinModule.Builder().build()).build().readValue<List<Hl7Dialect>>(it) }
            .associateBy { it.code }

    /** The dialect with [code], or null when there is none. */
    fun find(code: String): Hl7Dialect? = all[code]

    /** Every dialect, by code. */
    val codes: Set<String> get() = all.keys
}

private const val VALUE_TYPE = 2
private const val STRUCTURED_PARTS = 4

/** The value types of a coded answer, whose code is its first component. */
private val CODED = setOf("CE", "CWE", "CNE", "CF")

/** The value types that hold a document or a pointer to one, not a result. */
private val NOT_RESULTS = setOf("ED", "RP")
