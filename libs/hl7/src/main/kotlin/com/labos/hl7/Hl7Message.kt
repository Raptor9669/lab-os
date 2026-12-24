package com.labos.hl7

import ca.uhn.hl7v2.DefaultHapiContext
import ca.uhn.hl7v2.HL7Exception
import ca.uhn.hl7v2.model.GenericMessage
import ca.uhn.hl7v2.model.GenericSegment
import ca.uhn.hl7v2.model.Segment
import ca.uhn.hl7v2.parser.DefaultEscaping
import ca.uhn.hl7v2.parser.EncodingCharacters
import ca.uhn.hl7v2.parser.PipeParser
import ca.uhn.hl7v2.util.Terser
import com.labos.astm.MessageError
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val escaping = DefaultEscaping()

/** A segment of a message; fields and components are counted from 1, as HL7 does, and escapes are undone. */
class Hl7Segment internal constructor(
    private val segment: Segment,
    private val encoding: EncodingCharacters,
) {
    val name: String get() = segment.name

    /** The segment as it was sent, without the delimiters that end it. */
    internal val source: String get() = PipeParser.encode(segment, encoding)

    /** [component] of [field]'s first repeat; empty when it has none. */
    fun at(
        field: Int,
        component: Int,
    ): String = Terser.get(segment, field, 0, component, 1).orEmpty()

    /** The whole of [field], with every repeat and component of it. */
    fun text(field: Int): String = escaping.unescape(raw(field), encoding)

    /** The whole of [field] as it was sent, its escapes with it. */
    internal fun raw(field: Int): String =
        segment.getField(field).joinToString(encoding.repetitionSeparator.toString()) { PipeParser.encode(it, encoding) }
}

/** What the host made of a message, as the letter HL7 answers with. */
enum class Hl7Outcome(
    internal val letter: Char,
) {
    /** Kept, and read. */
    ACCEPTED('A'),

    /** Kept, but it couldn't be read. */
    ERROR('E'),

    /** Not a message the host takes. */
    REJECTED('R'),
}

/**
 * An HL7 v2 message of any version, its fields read by HAPI without holding the analyzer to the
 * standard's own rules. [unreadable] are the places of the lines that aren't segments, counted from 1.
 */
class Hl7Message private constructor(
    val segments: List<Hl7Segment>,
    val unreadable: List<Int>,
    private val encoding: EncodingCharacters,
) {
    private val header: Hl7Segment = segments.first()

    /** The message's type, such as ORU, and what triggered it, such as R01. */
    val type: String = header.at(TYPE, 1)
    val trigger: String = header.at(TYPE, 2)

    /** Whether the message holds an analyzer's results. */
    val hasResults: Boolean get() = type in RESULTS

    /** Whether the message is itself an acknowledgement, which is never acknowledged. */
    val acknowledges: Boolean get() = type == ACKNOWLEDGEMENT || type == ORDER_ANSWER

    /** Whether the message asks the host what to do. */
    val asks: Boolean get() = type == QUERY

    /** Whether a specimen comes before its orders, as in OUL, rather than after them. */
    internal val specimenFirst: Boolean get() = type == SPECIMEN_RESULTS

    /**
     * The host's acknowledgements of this message, as [outcome] and what the sender asked for in
     * MSH-15 and MSH-16 need: one, of the message as an application took it, when it asked for
     * nothing (HL7 v2 §2.9). [id] tells this acknowledgement from others, and [reason] says why the
     * message wasn't accepted.
     */
    fun acknowledgements(
        outcome: Hl7Outcome,
        id: String,
        at: LocalDateTime,
        reason: String? = null,
    ): List<String> {
        val accept = header.at(ACCEPT_ACKNOWLEDGEMENT, 1).takeIf { it in CONDITIONS }
        val application = header.at(APPLICATION_ACKNOWLEDGEMENT, 1).takeIf { it in CONDITIONS }
        val codes =
            if (accept == null && application == null) {
                listOf("A")
            } else {
                listOfNotNull("C".takeIf { wanted(accept, outcome) }, "A".takeIf { wanted(application, outcome) })
            }
        return codes.mapIndexed { index, level ->
            acknowledgement("$level${outcome.letter}", if (index == 0) id else "$id.$index", at, reason)
        }
    }

    private fun wanted(
        condition: String?,
        outcome: Hl7Outcome,
    ): Boolean =
        when (condition) {
            "AL" -> true
            "ER" -> outcome != Hl7Outcome.ACCEPTED
            "SU" -> outcome == Hl7Outcome.ACCEPTED
            else -> false
        }

    private fun acknowledgement(
        code: String,
        id: String,
        at: LocalDateTime,
        reason: String?,
    ): String {
        val type = listOf(ACKNOWLEDGEMENT, escaped(trigger), ACKNOWLEDGEMENT)
        return written(replyHeader(type, id, at, raw(PROFILE)), acknowledges(code) + listOfNotNull(reason?.let(::escaped)))
    }

    /**
     * The header of a message back to this one's sender, from the application it named. It keeps the
     * sender's version and character set, and [profile], which some analyzers check.
     */
    internal fun replyHeader(
        type: List<String>,
        id: String,
        at: LocalDateTime,
        profile: String,
        asked: List<String> = listOf("", ""),
    ): List<String> =
        listOf(
            "MSH",
            "${encoding.componentSeparator}${encoding.repetitionSeparator}${encoding.escapeCharacter}${encoding.subcomponentSeparator}",
            escaped(header.at(RECEIVING_APPLICATION, 1)).ifEmpty { HOST_NAME },
            escaped(header.at(RECEIVING_FACILITY, 1)),
            escaped(header.at(SENDING_APPLICATION, 1)),
            escaped(header.at(SENDING_FACILITY, 1)),
            at.format(TIMESTAMP),
            "",
            components(type),
            id,
            escaped(header.at(PROCESSING_ID, 1)).ifEmpty { "P" },
            escaped(header.at(VERSION, 1)).ifEmpty { DEFAULT_VERSION },
            "",
            "",
        ) + asked + listOf("", raw(CHARACTER_SET), "", "", profile)

    /** The MSA segment that answers this message with [code]. */
    internal fun acknowledges(code: String): List<String> = listOf("MSA", code, escaped(header.at(CONTROL_ID, 1)))

    /** [segments] as a message's text, each without the empty fields that end it. */
    internal fun written(vararg segments: List<String>): String =
        segments.joinToString("") { fields ->
            fields.dropLastWhile(String::isEmpty).joinToString(encoding.fieldSeparator.toString()) + SEGMENT_END
        }

    internal fun components(parts: List<String>): String = parts.joinToString(encoding.componentSeparator.toString())

    internal fun escaped(text: String): String = escaping.escape(text, encoding)

    /** The header's [field] as it was sent, with every repeat and component of it. */
    private fun raw(field: Int): String = header.raw(field)

    companion object {
        /** HL7's null: a field sent to say it has no value. */
        const val NULL = "\"\""

        /** Reads [text]; throws [MessageError] when it doesn't start with a message header. */
        fun parse(text: String): Hl7Message {
            val lines = text.split(LINE_END).filter { it.isNotBlank() }
            val first = lines.firstOrNull().orEmpty()
            if (!HEADER.containsMatchIn(first)) throw MessageError("it doesn't start with an MSH segment")
            val encoding = EncodingCharacters(first[SEPARATOR_AT], first.substring(SEPARATOR_AT + 1, SEPARATOR_AT + 1 + ENCODING_LENGTH))
            val unreadable = mutableListOf<Int>()
            val segments =
                DefaultHapiContext().use { context ->
                    val parser = context.pipeParser
                    val message = GenericMessage.UnknownVersion(context.modelClassFactory)
                    lines.mapIndexedNotNull { index, line ->
                        val separator = line.getOrElse(SEPARATOR_AT) { encoding.fieldSeparator }
                        if (!SEGMENT.matchesAt(line, 0) || separator != encoding.fieldSeparator) {
                            unreadable += index + 1
                            return@mapIndexedNotNull null
                        }
                        try {
                            val segment = GenericSegment(message, line.take(SEPARATOR_AT))
                            parser.parse(segment, line, encoding)
                            Hl7Segment(segment, encoding)
                        } catch (_: HL7Exception) {
                            unreadable += index + 1
                            null
                        }
                    }
                }
            if (segments.firstOrNull()?.name != "MSH") throw MessageError("its MSH segment can't be read")
            return Hl7Message(segments, unreadable, encoding)
        }

        private const val SEPARATOR_AT = 3
        private const val ENCODING_LENGTH = 4
        private const val SENDING_APPLICATION = 3
        private const val SENDING_FACILITY = 4
        private const val RECEIVING_APPLICATION = 5
        private const val RECEIVING_FACILITY = 6
        private const val TYPE = 9
        private const val CONTROL_ID = 10
        private const val PROCESSING_ID = 11
        private const val VERSION = 12
        private const val ACCEPT_ACKNOWLEDGEMENT = 15
        private const val APPLICATION_ACKNOWLEDGEMENT = 16
        private const val CHARACTER_SET = 18
        private const val PROFILE = 21
        private const val HOST_NAME = "Lab Connect"
        private const val DEFAULT_VERSION = "2.3.1"
        private const val SEGMENT_END = "\r"
        private const val ACKNOWLEDGEMENT = "ACK"
        private const val ORDER_ANSWER = "ORL"
        private const val QUERY = "QBP"
        private const val SPECIMEN_RESULTS = "OUL"
        private val RESULTS = setOf("ORU", SPECIMEN_RESULTS)

        /** When a sender wants an acknowledgement (HL7 table 0155): always, never, on an error, on success. */
        private val CONDITIONS = setOf("AL", "NE", "ER", "SU")
        private val LINE_END = Regex("\r\n|\r|\n")

        /** MSH, the field separator, the four encoding characters, with version 2.7's # after them or not, then the separator again. */
        private val HEADER = Regex("""^MSH([^\w\s])[^\w\s]{4}#?\1""")
        private val SEGMENT = Regex("[A-Z][A-Z0-9]{2}")
        private val TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
    }
}
