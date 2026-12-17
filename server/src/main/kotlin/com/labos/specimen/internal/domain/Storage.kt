package com.labos.specimen.internal.domain

import com.labos.catalog.Tube
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.specimen.SpecimenId
import java.time.Instant
import java.util.UUID

/** Where a rack is kept (ADR-064): the fridge is 2–8 °C. */
internal enum class RackTemperature(
    val code: String,
) {
    ROOM("room"),
    FRIDGE("fridge"),
    FROZEN("frozen"),
    ;

    companion object {
        fun fromCode(code: String): RackTemperature = entries.first { it.code == code }
    }
}

@JvmInline
internal value class RackId(
    val value: UUID,
)

/** A rack of a site: a grid of [rows] lettered A onwards by [columns] numbered from 1. */
internal data class Rack(
    val id: RackId,
    val siteId: SiteId,
    val name: String,
    val rows: Int,
    val columns: Int,
    val temperature: RackTemperature,
    val createdAt: Instant,
    val createdBy: UserId?,
    val retiredAt: Instant? = null,
) {
    val inUse: Boolean get() = retiredAt == null

    fun holds(position: Position): Boolean = position.row < rows && position.column <= columns

    /** Every position, row by row. */
    fun positions(): Sequence<Position> = (0 until rows).asSequence().flatMap { row -> (1..columns).map { Position(row, it) } }

    companion object {
        const val MAX_NAME = 40
        const val MAX_ROWS = 26
        const val MAX_COLUMNS = 30
    }
}

/** A rack's position: its row, from 0 for A, and its column, from 1. */
internal data class Position(
    val row: Int,
    val column: Int,
) : Comparable<Position> {
    val code: String get() = "${'A' + row}$column"

    override fun compareTo(other: Position): Int = compareValuesBy(this, other, Position::row, Position::column)

    companion object {
        private val FORMAT = Regex("^([A-Z])([1-9][0-9]?)$")

        /** [code] as staff type it, such as b4 or B4, or null when it isn't a position of any rack. */
        fun parse(code: String): Position? {
            val match = FORMAT.matchEntire(code.trim().uppercase()) ?: return null
            val column = match.groupValues[2].toInt()
            return if (column > Rack.MAX_COLUMNS) null else Position(match.groupValues[1].single() - 'A', column)
        }
    }
}

/** A rack as a sample names it. */
internal data class RackRef(
    val id: RackId,
    val name: String,
)

/** Where a sample is stored, and since when. */
internal data class Storage(
    val rack: RackRef,
    val position: Position,
    val stored: Step,
)

/** The biomedical waste categories of the Bio-Medical Waste Management Rules, 2016, Schedule I (ADR-064). */
internal enum class WasteCategory(
    val code: String,
) {
    YELLOW("yellow"),
    RED("red"),

    /** Translucent. */
    WHITE("white"),
    BLUE("blue"),
    ;

    companion object {
        fun fromCode(code: String): WasteCategory = entries.first { it.code == code }
    }
}

/** A sample's disposal, final. */
internal data class Disposal(
    val category: WasteCategory,
    val disposed: Step,
)

/** How many days stored samples of a tube type are kept, from 1 to [MAX_DAYS]; none until disposed of. */
internal object RetentionDays {
    const val MAX_DAYS = 3650

    fun valid(days: Int?): Boolean = days == null || days in 1..MAX_DAYS
}

/** A sample in a rack, as the rack shows it. */
internal data class Placement(
    val position: Position,
    val specimenId: SpecimenId,
    val sampleId: SampleId,
    val tube: Tube,
    val storedAt: Instant,
)
