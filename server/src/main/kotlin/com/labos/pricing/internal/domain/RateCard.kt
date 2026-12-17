package com.labos.pricing.internal.domain

import com.labos.platform.FieldError
import com.labos.pricing.RateCardId
import com.labos.pricing.RateCardInfo
import com.labos.pricing.RateCardKind
import java.time.Instant

/** Whether new visits may be priced on a card. A card is retired, never deleted, because visits name it. */
internal enum class RateCardStatus(
    val code: String,
) {
    ACTIVE("active"),
    RETIRED("retired"),
    ;

    companion object {
        fun fromCode(code: String): RateCardStatus = entries.first { it.code == code }
    }
}

/** What a card does with a test it has no price for (ADR-051). */
internal enum class UnlistedTests(
    val code: String,
) {
    /** The test can't be ordered on the card. */
    REFUSED("refused"),

    /** The test is charged at its walk-in price. */
    WALK_IN("walk_in"),
    ;

    companion object {
        fun fromCode(code: String): UnlistedTests = entries.first { it.code == code }
    }
}

/** A rate card other than the walk-in card (REQ-PRIC-004). */
internal data class RateCard(
    val id: RateCardId,
    val kind: RateCardKind,
    val name: String,
    val status: RateCardStatus,
    val referenceLabel: String?,
    val unlisted: UnlistedTests,
    val version: Int,
    val createdAt: Instant,
) {
    init {
        require(kind != RateCardKind.WALK_IN) { "The walk-in card is not one of the named cards" }
    }

    fun info(): RateCardInfo = RateCardInfo(id, kind, name, status == RateCardStatus.ACTIVE, referenceLabel)
}

/** A card's settings as the lab admin enters them. */
internal data class RateCardSettings(
    val name: String,
    val referenceLabel: String?,
    val unlisted: UnlistedTests,
)

/** The limits of a card's settings: a name of 1 to 60 characters, and a reference label of 1 to 40. */
internal object RateCardRules {
    const val NAME_LENGTH = 60
    const val LABEL_LENGTH = 40

    /** [settings] with spaces trimmed and an empty label as none, or every reason they can't be kept. */
    fun checked(settings: RateCardSettings): RateCardSettings {
        val name = settings.name.trim()
        val label = settings.referenceLabel?.trim()?.takeIf { it.isNotEmpty() }
        val errors = mutableListOf<FieldError>()
        if (name.isEmpty()) {
            errors += FieldError(NAME, "Required")
        } else if (name.length > NAME_LENGTH) {
            errors += FieldError(NAME, "Size")
        }
        if (label != null && label.length > LABEL_LENGTH) errors += FieldError(LABEL, "Size")
        if (errors.isNotEmpty()) throw InvalidRateCard(errors)
        return settings.copy(name = name, referenceLabel = label)
    }

    const val NAME = "name"
    const val LABEL = "referenceLabel"
}
