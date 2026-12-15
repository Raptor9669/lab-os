package com.labos.astm

/** A message that isn't one: it doesn't start with a header record, or its delimiters can't be read. */
class MessageError(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * The four delimiters of a CLSI LIS02-A2 message, which its header record defines in its second to
 * fifth characters, such as `H|\^&`.
 */
data class Delimiters(
    val field: Char,
    val repeat: Char,
    val component: Char,
    val escape: Char,
) {
    init {
        val all = listOf(field, repeat, component, escape)
        require(all.toSet().size == all.size) { "The four delimiters differ" }
        require(all.none { it.isLetterOrDigit() || it.isWhitespace() || it.code < SPACE }) { "A delimiter is a punctuation character" }
    }

    /** [text] with every delimiter in it written as its escape sequence. */
    fun escape(text: String): String =
        buildString {
            text.forEach { char ->
                when (char) {
                    escape -> append(escape).append('E').append(escape)
                    field -> append(escape).append('F').append(escape)
                    repeat -> append(escape).append('R').append(escape)
                    component -> append(escape).append('S').append(escape)
                    else -> append(char)
                }
            }
        }

    /** [text] with its delimiter escape sequences undone; any other sequence is kept as it is. */
    fun unescape(text: String): String {
        if (escape !in text) return text
        val sequences =
            mapOf(
                "${escape}F$escape" to field,
                "${escape}S$escape" to component,
                "${escape}R$escape" to repeat,
                "${escape}E$escape" to escape,
            )
        return buildString {
            var at = 0
            while (at < text.length) {
                val sequence = sequences.entries.firstOrNull { text.startsWith(it.key, at) }
                if (sequence == null) {
                    append(text[at])
                    at++
                } else {
                    append(sequence.value)
                    at += sequence.key.length
                }
            }
        }
    }

    companion object {
        private const val SPACE = 0x20
        private const val DEFINED_BY = 5

        /** The delimiters most instruments use, and the host writes with. */
        val STANDARD = Delimiters('|', '\\', '^', '&')

        /** The delimiters [header] defines. Throws [MessageError] unless it is a header record that defines four. */
        fun of(header: String): Delimiters {
            if (header.length < DEFINED_BY || header[0] != 'H') throw MessageError("A message starts with a header record")
            val (field, repeat, component, escape) = header.substring(1, DEFINED_BY).toList()
            return try {
                Delimiters(field, repeat, component, escape)
            } catch (invalid: IllegalArgumentException) {
                throw MessageError("The header's delimiters ${header.substring(1, DEFINED_BY)} can't be used: ${invalid.message}", invalid)
            }
        }
    }
}

/** Where one thing is in a record: a field, counted from 1 as LIS02-A2 does, so field 1 is the record type, and a component of it. */
data class FieldPosition(
    val field: Int,
    val component: Int = 1,
) {
    init {
        require(field >= 1 && component >= 1) { "Fields and components are counted from 1" }
    }
}

/**
 * One record of a message: its [text] as sent, and its fields split by the message's delimiters.
 * Fields are counted from 1, as LIS02-A2 counts them, so field 1 is the record type; a field the
 * record doesn't have is empty.
 */
class Record(
    val text: String,
    private val delimiters: Delimiters,
) {
    private val fields: List<String> = text.split(delimiters.field)

    /** The record type: H, P, O, R, C, Q, L, or another an instrument uses, such as M. */
    val type: Char = text.firstOrNull()?.uppercaseChar() ?: ' '

    /** Field [number]'s text as sent, delimiters and escape sequences included. */
    fun raw(number: Int): String = fields.getOrElse(number - 1) { "" }

    /** Field [number] whole, with escape sequences undone and nothing split. */
    fun text(number: Int): String = delimiters.unescape(raw(number))

    /** Field [number]'s repeats, each as its components, with escape sequences undone. */
    fun repeats(number: Int): List<List<String>> =
        raw(number).split(delimiters.repeat).map { repeat -> repeat.split(delimiters.component).map(delimiters::unescape) }

    /** The component at [position], in the field's first repeat; empty when there is none. */
    fun at(position: FieldPosition): String =
        raw(position.field)
            .substringBefore(delimiters.repeat)
            .split(delimiters.component)
            .getOrElse(position.component - 1) { "" }
            .let(delimiters::unescape)

    override fun toString(): String = "Record($type)"
}

/**
 * A CLSI LIS02-A2 message: a header record, then patient, order, result, comment and query records,
 * and a terminator record, each ended by CR.
 */
class AstmMessage(
    val delimiters: Delimiters,
    val records: List<Record>,
) {
    companion object {
        /**
         * Reads [text]: records ended by CR, with any LF ignored. Throws [MessageError] unless its
         * first record is a header that defines the delimiters.
         */
        fun parse(text: String): AstmMessage {
            val lines = text.replace("\n", "").split('\r').filter { it.isNotEmpty() }
            val header = lines.firstOrNull() ?: throw MessageError("The message is empty")
            val delimiters = Delimiters.of(header)
            return AstmMessage(delimiters, lines.map { Record(it, delimiters) })
        }
    }
}

/** A field to write: its repeats, each of its components, as plain text that the writer escapes. */
class FieldValue private constructor(
    internal val repeats: List<List<String>>,
) {
    companion object {
        fun of(text: String) = FieldValue(listOf(listOf(text)))

        fun components(vararg components: String) = FieldValue(listOf(components.toList()))

        fun repeats(repeats: List<List<String>>): FieldValue {
            require(repeats.isNotEmpty()) { "A field has at least one repeat" }
            return FieldValue(repeats)
        }
    }
}

/** Writes records with [delimiters], escaping what each field holds. */
class RecordWriter(
    private val delimiters: Delimiters = Delimiters.STANDARD,
) {
    /** The header record, which defines the delimiters, with [fields] by number from field 3 on. */
    fun header(fields: Map<Int, FieldValue>): String {
        require(fields.keys.all { it >= FIRST_HEADER_FIELD }) { "Fields 1 and 2 of a header are its type and the delimiters" }
        val definition = "${delimiters.repeat}${delimiters.component}${delimiters.escape}"
        return write('H', mapOf(2 to definition) + fields.mapValues { (_, value) -> text(value) })
    }

    /** A record of [type] with [fields] by number from field 2 on; the fields it doesn't name are empty. */
    fun record(
        type: Char,
        fields: Map<Int, FieldValue>,
    ): String {
        require(type != 'H') { "Write a header with header()" }
        require(fields.keys.all { it >= 2 }) { "Field 1 is the record type" }
        return write(type, fields.mapValues { (_, value) -> text(value) })
    }

    private fun text(value: FieldValue): String =
        value.repeats.joinToString(delimiters.repeat.toString()) { components ->
            components.joinToString(delimiters.component.toString(), transform = delimiters::escape)
        }

    private fun write(
        type: Char,
        fields: Map<Int, String>,
    ): String {
        val last = fields.keys.maxOrNull() ?: 1
        return (1..last).joinToString(delimiters.field.toString()) { number ->
            if (number ==
                1
            ) {
                type.toString()
            } else {
                fields[number].orEmpty()
            }
        }
    }

    private companion object {
        const val FIRST_HEADER_FIELD = 3
    }
}
