package com.labos.statutory.internal.domain

import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.InvalidInput
import com.labos.platform.SiteId
import com.labos.platform.StateConflict
import com.labos.platform.UserId
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/** The categories of the Bio-Medical Waste Management Rules, 2016, Schedule I, by the colour of their bag or container. */
enum class WasteCategory(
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

/** How a bag's waste was treated at the site before it left (rule 4 of the 2016 Rules has laboratory waste pre-treated). */
enum class Pretreatment(
    val code: String,
) {
    NONE("none"),
    AUTOCLAVE("autoclave"),
    MICROWAVE("microwave"),
    CHEMICAL("chemical"),
    ;

    companion object {
        fun fromCode(code: String): Pretreatment = entries.first { it.code == code }
    }
}

/** A bag as staff closed, weighed and labelled it. */
data class ClosedBag(
    val barcode: String,
    val category: WasteCategory,
    val weightGrams: Int,
    val pretreatment: Pretreatment,
) {
    fun errors(): List<FieldError> =
        buildList {
            when {
                barcode.isEmpty() -> add(FieldError("barcode", "Required"))
                !BARCODE.matches(barcode) -> add(FieldError("barcode", "Format"))
            }
            if (weightGrams !in WEIGHT_GRAMS) add(FieldError("weightGrams", "Range"))
        }

    companion object {
        /** 1 g to 100 kg: more than any bag holds, so a weight typed in the wrong unit is caught. */
        val WEIGHT_GRAMS = 1..100_000
        private val BARCODE = Regex("[A-Za-z0-9][A-Za-z0-9 ./_-]{3,59}")
    }
}

/** A bag on the register: waiting for the facility, handed over, or struck out. */
data class WasteBag(
    val id: UUID,
    val siteId: SiteId,
    val closed: ClosedBag,
    val closedAt: Instant,
    val closedBy: UserId,
    val handoverId: UUID?,
    val struckOut: StruckOut?,
    val version: Int,
) {
    /** Why a bag's entry doesn't count, and who said so. */
    data class StruckOut(
        val reason: String,
        val at: Instant,
        val by: UserId,
    )

    /** This bag with its entry struck out for the reason [entered]: once, and only while it is still at the site. */
    fun strikeOut(
        entered: String,
        at: Instant,
        by: UserId,
    ): WasteBag {
        val reason = entered.trim()
        when {
            struckOut != null -> throw WasteBagStruckOut()
            handoverId != null -> throw WasteBagHandedOver()
            reason.isEmpty() -> throw InvalidStrikeOut(listOf(FieldError("reason", "Required")))
            reason.length > MAX_REASON -> throw InvalidStrikeOut(listOf(FieldError("reason", "Size")))
        }
        return copy(struckOut = StruckOut(reason, at, by), version = version + 1)
    }

    private companion object {
        const val MAX_REASON = 500
    }
}

/** What staff record of a handover. */
data class HandoverForm(
    val facility: String,
    val vehicleNumber: String,
    val collectorName: String,
    val receiptNumber: String?,
) {
    fun errors(): List<FieldError> =
        buildList {
            required("facility", facility, MAX_FACILITY)
            required("vehicleNumber", vehicleNumber, MAX_VEHICLE)
            required("collectorName", collectorName, MAX_COLLECTOR)
            if (receiptNumber != null && receiptNumber.length > MAX_RECEIPT) add(FieldError("receiptNumber", "Size"))
        }

    private fun MutableList<FieldError>.required(
        field: String,
        value: String,
        max: Int,
    ) {
        if (value.isEmpty()) {
            add(FieldError(field, "Required"))
        } else if (value.length > max) {
            add(FieldError(field, "Size"))
        }
    }

    private companion object {
        const val MAX_FACILITY = 200
        const val MAX_VEHICLE = 20
        const val MAX_COLLECTOR = 100
        const val MAX_RECEIPT = 60
    }
}

/** Bags handed to the treatment facility together. */
data class WasteHandover(
    val id: UUID,
    val siteId: SiteId,
    val form: HandoverForm,
    val at: Instant,
    val by: UserId,
)

/** One day's bags of one category: what the register's daily line says. */
data class WasteTotal(
    val day: LocalDate,
    val category: WasteCategory,
    val bags: Int,
    val weightGrams: Long,
)

/** The days a register covers, both included, in India. */
data class RegisterPeriod(
    val from: LocalDate,
    val until: LocalDate,
) {
    val start: Instant get() = from.atStartOfDay(IST).toInstant()
    val end: Instant get() = until.plusDays(1).atStartOfDay(IST).toInstant()

    fun errors(today: LocalDate): List<FieldError> =
        when {
            until.isBefore(from) -> listOf(FieldError("until", "Order"))
            until.isAfter(today) -> listOf(FieldError("until", "Future"))
            ChronoUnit.DAYS.between(from, until) >= MAX_DAYS -> listOf(FieldError("from", "Size"))
            else -> emptyList()
        }

    companion object {
        const val MAX_DAYS = 31
    }
}

/** A site's register over a period: the bags closed in it, struck-out ones too, and the handovers made in it or of those bags. */
data class WasteRegister(
    val bags: List<WasteBag>,
    val handovers: List<WasteHandover>,
) {
    /** Each day's bags by category, in order; a bag struck out isn't counted. */
    val totals: List<WasteTotal> =
        bags
            .filter { it.struckOut == null }
            .groupBy { it.closedAt.atZone(IST).toLocalDate() to it.closed.category }
            .map { (line, bags) -> WasteTotal(line.first, line.second, bags.size, bags.sumOf { it.closed.weightGrams.toLong() }) }
            .sortedWith(compareBy({ it.day }, { it.category }))
}

/** A bag's bar code or weight breaks a rule. */
class InvalidWasteBag(
    errors: List<FieldError>,
) : InvalidInput("STATUTORY_WASTE_BAG_INVALID", "The bag isn't valid", errors)

/** The lab has another bag with this bar code. */
class WasteBagExists : StateConflict("STATUTORY_WASTE_BAG_EXISTS", "A bag with this bar code is already on the register")

/** The bag has left with the facility, so its entry stands. */
class WasteBagHandedOver : StateConflict("STATUTORY_WASTE_BAG_HANDED_OVER", "The bag has been handed over, so its entry stands")

/** The bag's entry is struck out already. */
class WasteBagStruckOut : StateConflict("STATUTORY_WASTE_BAG_STRUCK_OUT", "The bag's entry is already struck out")

/** A strike-out needs a reason, of 1 to 500 characters. */
class InvalidStrikeOut(
    errors: List<FieldError>,
) : InvalidInput("STATUTORY_STRIKE_OUT_INVALID", "Say why the entry is wrong", errors)

/** A handover's details break a rule. */
class InvalidHandover(
    errors: List<FieldError>,
) : InvalidInput("STATUTORY_HANDOVER_INVALID", "The handover isn't valid", errors)

/** A chosen bag isn't one waiting at the site: it was handed over or struck out meanwhile, or is another site's. */
class WasteBagNotWaiting :
    BusinessRuleViolation("STATUTORY_WASTE_BAG_NOT_WAITING", "A chosen bag is no longer waiting at this site: choose again")

/** The register's period breaks a rule. */
class InvalidRegisterPeriod(
    errors: List<FieldError>,
) : InvalidInput("STATUTORY_PERIOD_INVALID", "The period isn't valid", errors)
