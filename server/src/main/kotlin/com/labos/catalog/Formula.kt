package com.labos.catalog

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale

/** A formula that can't be read: it has something [Formula] doesn't take. */
class InvalidFormula : IllegalArgumentException("A formula is arithmetic on parameter codes in braces")

/** Who a formula is worked out for, when their sample was collected (ADR-149). */
data class FormulaPatient(
    /** Female or male; null for anyone else, for whom a formula by sex gives nothing. */
    val sex: RangeSex?,
    val ageYears: Int,
    /** The youngest they may be, when only a year or an age was given at registration (ADR-128). */
    val youngestYears: Int = ageYears,
)

/**
 * A calculated parameter's formula (ADR-071): arithmetic on other parameters of its version, each
 * named by its code in braces, as in `{TC} - {HDL} - {TG} / 5`. It takes numbers, `+ - * /`,
 * `^` for a power, brackets and a leading minus, and these words (ADR-149), nothing else:
 *
 * - `age`: the patient's completed years when the sample was collected
 * - `sex(a, b)`: `a` for a female patient, `b` for a male one, and nothing for anyone else
 * - `min(a, b)` and `max(a, b)`: the smaller and the larger
 * - `agefrom(18, a)`: `a` for a patient of at least that many years, and nothing for a younger one
 *
 * It is worked out by this evaluator alone, the same way every time.
 */
class Formula private constructor(
    /** The formula as the lab wrote it, trimmed, with its codes in capitals. */
    val text: String,
    private val root: Node,
) {
    /** The codes of the parameters the formula uses. */
    val inputs: Set<String> = root.all().mapNotNull { (it as? Input)?.code }.toSet()

    /** Whether the value depends on the patient's age or sex, so that correcting either changes it. */
    val usesPatient: Boolean = root.all().any { it is Age || it is BySex || it is FromAge }

    /**
     * The value for [values], by input code, of [patient]: null when an input has no value, a division is
     * by 0, a power has no real value, or the formula gives nothing for the patient. To 16 significant
     * digits; the parameter's decimals round it after.
     */
    fun evaluate(
        values: Map<String, BigDecimal>,
        patient: FormulaPatient,
    ): BigDecimal? {
        val value =
            try {
                root.value(Known(values, patient))
            } catch (_: ArithmeticException) {
                null // Too large or too small for any number.
            }
        return value
            ?.takeIf { it.precision() - it.scale() <= MAX_DIGITS }
            ?.let { if (it.scale() > MAX_DIGITS) it.setScale(MAX_DIGITS, RoundingMode.HALF_UP) else it }
            ?.stripTrailingZeros()
    }

    override fun equals(other: Any?): Boolean = other is Formula && other.text == text

    override fun hashCode(): Int = text.hashCode()

    override fun toString(): String = "Formula($text)"

    /** What a formula is worked out from. */
    private class Known(
        val values: Map<String, BigDecimal>,
        val patient: FormulaPatient,
    )

    private sealed interface Node {
        val parts: List<Node> get() = emptyList()

        fun value(known: Known): BigDecimal?

        /** This node and every one within it. */
        fun all(): List<Node> = listOf(this) + parts.flatMap { it.all() }
    }

    private data class Constant(
        val number: BigDecimal,
    ) : Node {
        override fun value(known: Known) = number
    }

    private data class Input(
        val code: String,
    ) : Node {
        override fun value(known: Known) = known.values[code]
    }

    private data object Age : Node {
        override fun value(known: Known): BigDecimal = known.patient.ageYears.toBigDecimal()
    }

    private data class BySex(
        val female: Node,
        val male: Node,
    ) : Node {
        override val parts get() = listOf(female, male)

        override fun value(known: Known) =
            when (known.patient.sex) {
                RangeSex.FEMALE -> female.value(known)
                RangeSex.MALE -> male.value(known)
                RangeSex.ANY, null -> null
            }
    }

    private data class FromAge(
        val years: Int,
        val operand: Node,
    ) : Node {
        override val parts get() = listOf(operand)

        override fun value(known: Known) = if (known.patient.youngestYears < years) null else operand.value(known)
    }

    private data class Negated(
        val operand: Node,
    ) : Node {
        override val parts get() = listOf(operand)

        override fun value(known: Known) = operand.value(known)?.negate()
    }

    /** One of the operators `+ - * / ^`, or `min` or `max`, on two operands. */
    private data class Operation(
        val left: Node,
        val right: Node,
        val apply: (BigDecimal, BigDecimal) -> BigDecimal?,
    ) : Node {
        override val parts get() = listOf(left, right)

        override fun value(known: Known): BigDecimal? {
            val a = left.value(known) ?: return null
            val b = right.value(known) ?: return null
            return apply(a, b)
        }
    }

    /**
     * Reads `expression := term (+|- term)*`, `term := factor (*|/ factor)*`, `factor := -factor | base (^ factor)?`
     * and `base := number | {CODE} | (expression) | age | word(expression, expression)`, so `-2 ^ 2` is -4.
     */
    private class Parser(
        private val text: String,
    ) {
        private var at = 0

        fun formula(): Formula {
            val root = expression(0)
            skipSpaces()
            if (at != text.length) throw InvalidFormula()
            return Formula(text, root)
        }

        private fun expression(depth: Int): Node {
            var node = term(depth)
            while (peek() == '+' || peek() == '-') {
                val operator = text[at++]
                node = Operation(node, term(depth), if (operator == '+') PLUS else MINUS)
            }
            return node
        }

        private fun term(depth: Int): Node {
            var node = factor(depth)
            while (peek() == '*' || peek() == '/') {
                val operator = text[at++]
                node = Operation(node, factor(depth), if (operator == '*') TIMES else OVER)
            }
            return node
        }

        private fun factor(depth: Int): Node {
            if (depth > MAX_DEPTH) throw InvalidFormula()
            if (peek() == '-') {
                at++
                return Negated(factor(depth + 1))
            }
            val base = base(depth)
            if (peek() != '^') return base
            at++
            return Operation(base, factor(depth + 1), POWER)
        }

        private fun base(depth: Int): Node {
            val next = peek() ?: throw InvalidFormula()
            return when {
                next == '(' -> {
                    at++
                    expression(depth + 1).also { take(')') }
                }

                next == '{' -> {
                    input()
                }

                next.isDigit() -> {
                    Constant(number())
                }

                else -> {
                    word(depth)
                }
            }
        }

        private fun word(depth: Int): Node {
            val word = WORD.matchAt(text, at)?.value ?: throw InvalidFormula()
            at += word.length
            return when (word) {
                "age" -> Age
                "sex" -> pair(depth, ::BySex)
                "min" -> pair(depth) { a, b -> Operation(a, b, BigDecimal::min) }
                "max" -> pair(depth) { a, b -> Operation(a, b, BigDecimal::max) }
                "agefrom" -> fromAge(depth)
                else -> throw InvalidFormula()
            }
        }

        private fun pair(
            depth: Int,
            node: (Node, Node) -> Node,
        ): Node {
            take('(')
            val first = expression(depth + 1)
            take(',')
            val second = expression(depth + 1)
            take(')')
            return node(first, second)
        }

        private fun fromAge(depth: Int): Node {
            take('(')
            skipSpaces()
            val years = number().takeIf { it.scale() == 0 && it <= MAX_AGE } ?: throw InvalidFormula()
            take(',')
            val operand = expression(depth + 1)
            take(')')
            return FromAge(years.toInt(), operand)
        }

        private fun take(expected: Char) {
            if (peek() != expected) throw InvalidFormula()
            at++
        }

        private fun input(): Node {
            val end = text.indexOf('}', at)
            if (end < 0) throw InvalidFormula()
            val code = text.substring(at + 1, end)
            if (!CODE.matches(code)) throw InvalidFormula()
            at = end + 1
            return Input(code)
        }

        private fun number(): BigDecimal {
            val match = NUMBER.matchAt(text, at) ?: throw InvalidFormula()
            at = match.range.last + 1
            return BigDecimal(match.value)
        }

        private fun peek(): Char? {
            skipSpaces()
            return text.getOrNull(at)
        }

        private fun skipSpaces() {
            while (at < text.length && text[at] == ' ') at++
        }
    }

    companion object {
        const val MAX_LENGTH = 200

        /** Brackets nested deeper than this are refused, so a formula can't exhaust the stack. */
        private const val MAX_DEPTH = 20
        private val EXACT = MathContext.DECIMAL64

        /** A power of a fraction is worked out in binary, good to this many digits. */
        private val POWERS = MathContext(15)

        /** A whole power up to this is worked out in decimals. */
        private val MAX_WHOLE_POWER = BigDecimal(99)

        /** A value with more digits than this before the point is no result; after it, they round away. */
        private const val MAX_DIGITS = 30
        private val MAX_AGE = BigDecimal(150)
        private val CODE = Regex("^[A-Z][A-Z0-9-]{0,15}$")
        private val NUMBER = Regex("""\d{1,9}(\.\d{1,6})?""")
        private val BRACED = Regex("""\{([^}]*)}""")
        private val WORD = Regex("[a-z]+")

        private val PLUS = { a: BigDecimal, b: BigDecimal -> a.add(b, EXACT) }
        private val MINUS = { a: BigDecimal, b: BigDecimal -> a.subtract(b, EXACT) }
        private val TIMES = { a: BigDecimal, b: BigDecimal -> a.multiply(b, EXACT) }
        private val OVER = { a: BigDecimal, b: BigDecimal -> if (b.signum() == 0) null else a.divide(b, EXACT) }
        private val POWER = ::power

        /** [base] to [exponent], or null when that is no real number. [StrictMath] gives the same digits on every machine. */
        private fun power(
            base: BigDecimal,
            exponent: BigDecimal,
        ): BigDecimal? {
            val whole = exponent.stripTrailingZeros().scale() <= 0
            return when {
                base.signum() == 0 && exponent.signum() < 0 -> null
                whole && exponent.abs() <= MAX_WHOLE_POWER -> base.pow(exponent.toInt(), EXACT)
                base.signum() < 0 -> null
                else -> StrictMath.pow(base.toDouble(), exponent.toDouble()).takeIf { it.isFinite() }?.let { BigDecimal(it, POWERS) }
            }
        }

        /** [text] with its codes in capitals and its words in small letters, so two spellings of one formula are equal. */
        private fun normalised(text: String): String =
            BRACED.replace(text.lowercase(Locale.ROOT)) { "{" + it.groupValues[1].trim().uppercase(Locale.ROOT) + "}" }

        /** [text] read as a formula; [InvalidFormula] when it is empty, too long or anything but what the class describes. */
        fun parse(text: String): Formula {
            val trimmed = text.trim()
            if (trimmed.isEmpty() || trimmed.length > MAX_LENGTH) throw InvalidFormula()
            return Parser(normalised(trimmed)).formula()
        }
    }
}
