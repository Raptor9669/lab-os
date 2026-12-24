package com.labos.hl7

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * An analyzer's question which tests a sample is to have, as IHE's Laboratory Analytical Workflow
 * (LAW) profile has it: LAB-27, PaLM TF-2b §3.27 (ADR-134). [record] is its place in the message,
 * counted from 1. The host answers the question on the same connection ([answered]), then sends the
 * tests in a message of its own ([ordered]).
 */
class SampleQuery private constructor(
    private val message: Hl7Message,
    private val query: Hl7Segment,
    val record: Int,
) {
    /** The ID on the sample's container. */
    val sampleId: String get() = query.at(CONTAINER, 1)

    /** Why the host can't answer it; null when it can: it answers for one sample named by its ID. */
    val refusal: String? =
        when {
            query.at(NAME, 1) !in FOR_ONE_SAMPLE -> "Lab Connect answers a query for one sample by its ID, not ${query.at(NAME, 1)}"
            sampleId.isEmpty() || sampleId == Hl7Message.NULL -> "The query names no sample"
            else -> null
        }

    /** The host's RSP^K11, as [id]: the query accepted, or refused with the [refusal]. */
    fun answered(
        id: String,
        at: LocalDateTime,
    ): String {
        val header = message.replyHeader(listOf("RSP", "K11", "RSP_K11"), id, at, QUERY_PROFILE)
        val acknowledged = listOf("QAK", query.raw(TAG), if (refusal == null) "OK" else "AR", query.raw(NAME))
        val question = listOf(query.source)
        val reason = refusal ?: return message.written(header, message.acknowledges("AA"), acknowledged, question)
        val code = message.components(listOf("103", "Table value not found", "HL70357"))
        val error = listOf("ERR", "", "", code, "E", "", "", "", message.escaped(reason))
        return message.written(header, message.acknowledges("AR"), error, acknowledged, question)
    }

    /**
     * The host's OML^O33, as [id], with [tests] to run on the sample, each an order of its own named
     * by a new ID of [orderId]; without tests it says there is no work for the sample. The sample's
     * type isn't known here, so it is sent as HL7's null.
     */
    fun ordered(
        tests: List<String>,
        orders: Hl7Orders,
        id: String,
        at: LocalDateTime,
        orderId: () -> String,
    ): String {
        val time = at.format(TIMESTAMP)
        val header = message.replyHeader(listOf("OML", "O33", "OML_O33"), id, at, ORDER_PROFILE, listOf("NE", "AL"))
        val none = List(SPECIMEN_ROLE_GAP) { "" }
        val specimen = listOf("SPM", "1", "", "", Hl7Message.NULL) + none + (if (tests.isEmpty()) UNKNOWN else PATIENT)
        val container =
            if (tests.isEmpty()) {
                // The places the query named, given back.
                listOf("SAC", "", "", query.raw(CONTAINER), "", "", "", "", "", "", query.raw(CARRIER), query.raw(CARRIER_POSITION))
            } else {
                listOf("SAC", "", "", query.raw(CONTAINER))
            }
        val work =
            if (tests.isEmpty()) {
                listOf(common("DC", time))
            } else {
                tests.flatMap { test ->
                    val code = message.escaped(test)
                    val service = message.components(listOf(code, code, orders.codingSystem))
                    listOf(common("NW", time), listOf("OBR", "", orderId(), "", service))
                }
            }
        return message.written(header, specimen, container, *work.toTypedArray())
    }

    private fun common(
        control: String,
        time: String,
    ): List<String> = listOf("ORC", control, "", "", "", "", "", "", "", time)

    companion object {
        /** The question [message] asks; null when it names none. */
        fun of(message: Hl7Message): SampleQuery? {
            val place = message.segments.indexOfFirst { it.name == "QPD" }
            return if (message.asks && place >= 0) SampleQuery(message, message.segments[place], place + 1) else null
        }

        /** The queries for one sample by its ID (HL7 table 0471 as LAW has it); the second also says which rack it is in. */
        private val FOR_ONE_SAMPLE = setOf("WOS", "WOS_INFORMATIONAL_RACK")
        private val TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
        private const val NAME = 1
        private const val TAG = 2
        private const val CONTAINER = 3
        private const val CARRIER = 4
        private const val CARRIER_POSITION = 5
        private const val QUERY_PROFILE = "LAB-27^IHE"
        private const val ORDER_PROFILE = "LAB-28^IHE"

        /** The fields between a specimen's type (SPM-4) and its role (SPM-11). */
        private const val SPECIMEN_ROLE_GAP = 6
        private const val PATIENT = "P"
        private const val UNKNOWN = "U"
    }
}

/** What an analyzer made of the tests it was sent (ORL^O34): whether it took the message, and how many of them it refused. */
data class OrdersAnswer(
    val taken: Boolean,
    val refused: Int,
) {
    companion object {
        /** The answer in [message]; null when it isn't one. */
        fun of(message: Hl7Message): OrdersAnswer? {
            if (message.type != "ORL") return null
            return OrdersAnswer(
                taken = message.segments.firstOrNull { it.name == "MSA" }?.at(1, 1) == "AA",
                refused = message.segments.count { it.name == "ORC" && it.at(1, 1) == "UA" },
            )
        }
    }
}
