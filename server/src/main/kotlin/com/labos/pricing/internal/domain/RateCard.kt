package com.labos.pricing.internal.domain

import com.labos.platform.BusinessDetails
import com.labos.platform.FieldError
import com.labos.platform.Paise
import com.labos.pricing.RateCardClient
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
    /** Whether its payer settles later (ADR-136). */
    val onCredit: Boolean,
    /** Whom its bills are made out to (ADR-153). */
    val client: RateCardClient?,
    /** How much its payer may owe before the lab wants to know (ADR-156); only a card on credit has one. */
    val creditLimit: Paise?,
    val version: Int,
    val createdAt: Instant,
) {
    init {
        require(kind != RateCardKind.WALK_IN) { "The walk-in card is not one of the named cards" }
    }

    fun info(): RateCardInfo = RateCardInfo(id, kind, name, status == RateCardStatus.ACTIVE, referenceLabel, onCredit, client, creditLimit)
}

/** A card's settings as the lab admin enters them. */
internal data class RateCardSettings(
    val name: String,
    val referenceLabel: String?,
    val unlisted: UnlistedTests,
    val onCredit: Boolean = false,
    val client: RateCardClient? = null,
    val creditLimit: Paise? = null,
)

/** The limits of a card's settings: a name of 1 to 60 characters, a reference label of 1 to 40, and a client as bills print one. */
internal object RateCardRules {
    const val NAME_LENGTH = 60
    const val LABEL_LENGTH = 40
    const val CLIENT_NAME_LENGTH = 200

    /** One rupee to ten crore. */
    val CREDIT_LIMITS = Paise(100)..Paise(10_000_000_000)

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
        val client = settings.client?.let { client(it, errors) }
        val limit = settings.creditLimit
        if (limit != null && (!settings.onCredit || limit !in CREDIT_LIMITS)) {
            errors += FieldError(CREDIT_LIMIT, if (settings.onCredit) "Size" else "NotAllowed")
        }
        if (errors.isNotEmpty()) throw InvalidRateCard(errors)
        return settings.copy(name = name, referenceLabel = label, client = client)
    }

    /** [entered] as a bill prints it, or null when nothing was entered; what is wrong with it goes in [errors]. */
    private fun client(
        entered: RateCardClient,
        errors: MutableList<FieldError>,
    ): RateCardClient? {
        val name = entered.legalName.trim()
        val address = entered.address?.takeIf { it.isNotBlank() }
        val gstin = entered.gstin?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        if (name.isEmpty() && address == null && gstin == null) return null
        if (name.isEmpty()) errors += FieldError(CLIENT_NAME, "Required")
        if (name.length > CLIENT_NAME_LENGTH) errors += FieldError(CLIENT_NAME, "Size")
        val printed = address?.let(BusinessDetails::address)
        if (address != null && printed == null) errors += FieldError(CLIENT_ADDRESS, "Size")
        if (gstin != null && !BusinessDetails.isGstin(gstin)) errors += FieldError(CLIENT_GSTIN, "Pattern")
        return RateCardClient(name, printed, gstin)
    }

    const val NAME = "name"
    const val LABEL = "referenceLabel"
    private const val CREDIT_LIMIT = "creditLimitPaise"
    private const val CLIENT_NAME = "client.legalName"
    private const val CLIENT_ADDRESS = "client.address"
    private const val CLIENT_GSTIN = "client.gstin"
}
