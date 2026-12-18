package com.labos.catalog

import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale

/** Why a formula can't be read, as a code: Format for anything but numbers, codes in braces, `+ - * /` and brackets. */
class InvalidFormula : IllegalArgumentException("A formula is arithmetic on parameter codes in braces")

/**
 * A calculated parameter's formula (ADR-071): arithmetic on other parameters of its version, each
 * named by its code in braces, as in `{TC} - {HDL} - {TG} / 5`. It takes numbers, `+ - * /`,
 * brackets and a leading minus, nothing else, and is worked out exactly, by this evaluator alone.
 */
class Formula private constructor(
    /** The formula as the lab wrote it, trimmed, with its codes in capitals. */
    val text: String,
    private val root: Node,
) {
    /** The codes of the parameters the formula uses. */
    val inputs: Set<String> = buildSet { root.collect(this) }

    /**
     * The value for [values], by input code: null when an input has no value or a division is by 0.
     * Exact to 16 significant digits; the parameter's decimals round it after.
     */
    fun evaluate(values: Map<String, BigDecimal>): BigDecimal? = root.value(values)?.stripTrailingZeros()

    override fun equals(other: Any?): Boolean = other is Formula && other.text == text

    override fun hashCode(): Int = text.hashCode()

    override fun toString(): String = "Formula($text)"

    private sealed interface Node {
        fun value(values: Map<String, BigDecimal>): BigDecimal?

        fun collect(into: MutableSet<String>) {}
    }

    private data class Constant(
        val number: BigDecimal,
    ) : Node {
        override fun value(values: Map<String, BigDecimal>) = number
    }

    private data class Input(
        val code: String,
    ) : Node {
        override fun value(values: Map<String, BigDecimal>) = values[code]

        override fun collect(into: MutableSet<String>) {
            into += code
        }
    }

    private data class Negated(
        val operand: Node,
    ) : Node {
        override fun value(values: Map<String, BigDecimal>) = operand.value(values)?.negate()

        override fun collect(into: MutableSet<String>) = operand.collect(into)
    }

    private data class Operation(
        val operator: Char,
        val left: Node,
        val right: Node,
    ) : Node {
        override fun value(values: Map<String, BigDecimal>): BigDecimal? {
            val a = left.value(values) ?: return null
            val b = right.value(values) ?: return null
            return when (operator) {
                '+' -> a.add(b, EXACT)
                '-' -> a.subtract(b, EXACT)
                '*' -> a.multiply(b, EXACT)
                else -> if (b.signum() == 0) null else a.divide(b, EXACT)
            }
        }

        override fun collect(into: MutableSet<String>) {
            left.collect(into)
            right.collect(into)
        }
    }

    /** Reads `expression := term (+|- term)*`, `term := factor (*|/ factor)*`, `factor := -factor | number | {CODE} | (expression)`. */
    private class Parser(
        private val text: String,
    ) {
        private var at = 0

        fun formula(): Formula {
            val root = expression(0)
            skipSpaces()
            if (at != text.length) throw InvalidFormula()
            return Formula(normalised(), root)
        }

        private fun expression(depth: Int): Node {
            var node = term(depth)
            while (peek() == '+' || peek() == '-') {
                val operator = text[at++]
                node = Operation(operator, node, term(depth))
            }
            return node
        }

        private fun term(depth: Int): Node {
            var node = factor(depth)
            while (peek() == '*' || peek() == '/') {
                val operator = text[at++]
                node = Operation(operator, node, factor(depth))
            }
            return node
        }

        private fun factor(depth: Int): Node {
            if (depth > MAX_DEPTH) throw InvalidFormula()
            return when (val next = peek()) {
                '-' -> {
                    at++
                    Negated(factor(depth + 1))
                }

                '(' -> {
                    at++
                    val inner = expression(depth + 1)
                    if (peek() != ')') throw InvalidFormula()
                    at++
                    inner
                }

                '{' -> {
                    input()
                }

                else -> {
                    if (next != null && next.isDigit()) number() else throw InvalidFormula()
                }
            }
        }

        private fun input(): Node {
            val end = text.indexOf('}', at)
            if (end < 0) throw InvalidFormula()
            val code = text.substring(at + 1, end).trim().uppercase(Locale.ROOT)
            if (!CODE.matches(code)) throw InvalidFormula()
            at = end + 1
            return Input(code)
        }

        private fun number(): Node {
            val match = NUMBER.matchAt(text, at) ?: throw InvalidFormula()
            at = match.range.last + 1
            return Constant(BigDecimal(match.value))
        }

        private fun peek(): Char? {
            skipSpaces()
            return text.getOrNull(at)
        }

        private fun skipSpaces() {
            while (at < text.length && text[at] == ' ') at++
        }

        /** The formula with every code in braces in capitals, so two spellings of one formula are equal. */
        private fun normalised(): String =
            BRACED.replace(text) { "{" + it.groupValues[1].trim().uppercase(Locale.ROOT) + "}" }
    }

    companion object {
        const val MAX_LENGTH = 200

        /** Brackets nested deeper than this are refused, so a formula can't exhaust the stack. */
        private const val MAX_DEPTH = 20
        private val EXACT = MathContext.DECIMAL64
        private val CODE = Regex("^[A-Z][A-Z0-9-]{0,15}$")
        private val NUMBER = Regex("""\d{1,9}(\.\d{1,6})?""")
        private val BRACED = Regex("""\{([^}]*)}""")

        /** [text] read as a formula; [InvalidFormula] when it is empty, too long or anything but arithmetic on codes. */
        fun parse(text: String): Formula {
            val trimmed = text.trim()
            if (trimmed.isEmpty() || trimmed.length > MAX_LENGTH) throw InvalidFormula()
            return Parser(trimmed).formula()
        }
    }
}
