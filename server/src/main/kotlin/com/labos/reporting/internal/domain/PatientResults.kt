package com.labos.reporting.internal.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * A signed report's results as its patient reads them on their phone (REQ-REPT-046, ADR-158): the
 * values, units, ranges and marks the version prints, and where each number lies against its range. It
 * is taken from what was signed and works out nothing about health: a value that isn't a plain
 * number, or has no range, is shown as text only.
 */
data class PatientResults(
    val tests: List<Test>,
    val comment: String?,
) {
    override fun toString(): String = "PatientResults(tests=${tests.size})"

    data class Test(
        val name: String,
        val comment: String?,
        val lines: List<Line>,
    )

    data class Line(
        val name: String,
        val value: String,
        val unit: String,
        val range: String,
        val standing: Standing?,
        /** Where the value lies on a bar whose range takes its middle half, from 0 to 100; null without both limits. */
        val position: Int?,
        /** The values over time, the oldest first and this one last; empty with none before it. */
        val history: List<Dated>,
        /** The points of a line through [history]; null unless every value is a number of its own day. */
        val trend: String?,
        val narrative: Boolean,
    )

    data class Dated(
        val date: String,
        val value: String,
    )

    /** How the report marks a value against the lab's range; [code] names its words on the page. */
    enum class Standing(
        val code: String,
    ) {
        BELOW("below"),
        WITHIN("within"),
        ABOVE("above"),
        BELOW_CRITICAL("below-critical"),
        ABOVE_CRITICAL("above-critical"),
        ABNORMAL("abnormal"),
    }

    companion object {
        /** The box a trend line is drawn in, and the room kept above and below it. */
        const val TREND_WIDTH = 100
        const val TREND_HEIGHT = 30
        private const val MARGIN = 3

        /** Where a range starts and ends on its bar, and how near its ends a value far outside is drawn. */
        private const val RANGE_START = 25
        private const val RANGE_WIDTH = 50
        private const val EDGE = 2
        private const val SCALE = 6

        private val NUMBER = Regex("""^-?\d+(\.\d+)?$""")
        private val DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy")

        /** [signed]'s results, as the version signed from it prints them. */
        fun of(signed: ReportModel): PatientResults =
            PatientResults(
                tests =
                    signed.tests.map { test ->
                        Test(test.name, test.comment, test.lines.map { line(it, test) })
                    },
                comment = signed.comment,
            )

        private fun line(
            line: ReportModel.Line,
            test: ReportModel.Test,
        ): Line {
            val value = number(line.value)
            val limits = Limits.of(line.range)
            val history = history(line, test)
            return Line(
                name = line.name,
                value = line.value,
                unit = line.unit,
                range = line.range,
                standing = standing(line.flag, value, limits),
                position = value?.let(limits::position),
                history = history,
                trend = trend(history),
                narrative = line.narrative,
            )
        }

        /** What the report's own mark says; without one, within only when the numbers show it was compared. */
        private fun standing(
            flag: String,
            value: BigDecimal?,
            limits: Limits,
        ): Standing? =
            when (flag) {
                "L" -> Standing.BELOW
                "H" -> Standing.ABOVE
                "LL" -> Standing.BELOW_CRITICAL
                "HH" -> Standing.ABOVE_CRITICAL
                "A" -> Standing.ABNORMAL
                else -> Standing.WITHIN.takeIf { value != null && limits.hold(value) }
            }

        private fun history(
            line: ReportModel.Line,
            test: ReportModel.Test,
        ): List<Dated> {
            // An earlier value prints with its mark after it, as `12.4 L`; the latest is first.
            val before = test.earlier.zip(line.earlier).filter { it.second.isNotBlank() }
            if (before.isEmpty()) return emptyList()
            return before.map { (date, value) -> Dated(date, value) }.reversed() + Dated(test.collectedAt.substringBefore(' '), line.value)
        }

        private fun trend(history: List<Dated>): String? {
            val points =
                history.map { dated ->
                    val value = number(dated.value.substringBefore(' ')) ?: return null
                    val day = runCatching { LocalDate.parse(dated.date, DATE) }.getOrNull() ?: return null
                    day to value
                }
            if (points.size < 2 || points.map { it.first }.toSet().size < points.size) return null
            val days = ChronoUnit.DAYS.between(points.first().first, points.last().first)
            val low = points.minOf { it.second }
            val spread = points.maxOf { it.second } - low
            return points.joinToString(" ") { (day, value) ->
                val x = ChronoUnit.DAYS.between(points.first().first, day) * (TREND_WIDTH - 2 * MARGIN) / days + MARGIN
                val height = TREND_HEIGHT - 2 * MARGIN
                val up = if (spread.signum() == 0) height / 2 else share(value - low, spread, height)
                "$x,${TREND_HEIGHT - MARGIN - up}"
            }
        }

        private fun share(
            part: BigDecimal,
            whole: BigDecimal,
            of: Int,
        ): Int = part.divide(whole, SCALE, RoundingMode.HALF_UP).multiply(of.toBigDecimal()).setScale(0, RoundingMode.HALF_UP).toInt()

        private fun number(text: String): BigDecimal? = text.takeIf(NUMBER::matches)?.toBigDecimal()
    }

    /** The limits a printed range names: `12.0–15.5`, `≤ 5.0` or `≥ 40`, as [ReportFormat.range] writes them. */
    private data class Limits(
        val low: BigDecimal?,
        val high: BigDecimal?,
    ) {
        fun hold(value: BigDecimal): Boolean =
            (low != null || high != null) && (low == null || value >= low) && (high == null || value <= high)

        fun position(value: BigDecimal): Int? {
            if (low == null || high == null || low >= high) return null
            val along = share(value - low, high - low, RANGE_WIDTH)
            return (RANGE_START + along).coerceIn(EDGE, TREND_WIDTH - EDGE)
        }

        companion object {
            fun of(range: String): Limits =
                when {
                    range.startsWith("≤ ") -> {
                        Limits(null, number(range.drop(2)))
                    }

                    range.startsWith("≥ ") -> {
                        Limits(number(range.drop(2)), null)
                    }

                    else -> {
                        range.split('–').takeIf { it.size == 2 }?.let { (low, high) -> Limits(number(low), number(high)) }
                            ?: Limits(null, null)
                    }
                }
        }
    }
}
