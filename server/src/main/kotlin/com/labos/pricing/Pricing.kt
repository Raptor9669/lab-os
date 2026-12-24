package com.labos.pricing

import com.labos.catalog.OrderablePackage
import com.labos.catalog.OrderableTest
import com.labos.catalog.PackageId
import com.labos.catalog.TestId
import com.labos.platform.Paise
import java.time.Instant
import java.util.UUID

/** A rate card of the lab's, other than its walk-in card (ADR-051). Never shared across labs. */
@JvmInline
value class RateCardId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** Whom a rate card prices for (guide §22.10, plan §3.1). */
enum class RateCardKind(
    val code: String,
) {
    /** The lab's own prices, for every visit not made on another card. */
    WALK_IN("walk_in"),

    /** A government or insurance scheme, such as CGHS or ECHS. */
    SCHEME("scheme"),

    /** A company whose staff the lab tests. */
    CORPORATE("corporate"),

    /** A hospital, clinic or lab that sends the lab its samples. */
    B2B("b2b"),

    /** A health camp. */
    CAMP("camp"),
    ;

    companion object {
        fun fromCode(code: String): RateCardKind = entries.first { it.code == code }
    }
}

/** Whom a rate card's bills are made out to: a company, or a hospital, clinic or lab (ADR-153). */
data class RateCardClient(
    val legalName: String,
    val address: String? = null,
    val gstin: String? = null,
)

/** A rate card other than the walk-in card, as a visit is priced on it. */
data class RateCardInfo(
    val id: RateCardId,
    val kind: RateCardKind,
    val name: String,
    /** Whether new visits may be priced on it. */
    val active: Boolean,
    /** What the desk must enter for a visit on the card, such as "CGHS card number"; null when it asks for nothing. */
    val referenceLabel: String?,
    /** Whether its payer settles later, such as each month, so reports aren't held for what is due (ADR-136). */
    val onCredit: Boolean = false,
    /** Whom its bills are made out to; null when they name the patient only. */
    val client: RateCardClient? = null,
    /** How much its payer may owe before the lab wants to know (ADR-156); null for no limit. */
    val creditLimit: Paise? = null,
)

/** One test of a quote, at its price. */
data class QuoteLine(
    val test: OrderableTest,
    val amount: Paise,
    /** Whether the card has no price for the test, so it is at the walk-in price, as the card allows. */
    val atWalkInRate: Boolean = false,
)

/** One package of a quote, at its price, which covers its tests (ADR-052). */
data class PackageQuoteLine(
    val pkg: OrderablePackage,
    val amount: Paise,
    /** Whether the card has no price for the package, so it is at the walk-in price, as the card allows. */
    val atWalkInRate: Boolean = false,
)

/**
 * What a list of tests and packages costs at [pricedAt], on [card], or at the walk-in rate when it
 * is null (REQ-PRIC-002, REQ-PRIC-005, REQ-PRIC-006).
 */
data class Quote(
    /** The tests ordered on their own. */
    val lines: List<QuoteLine>,
    val total: Paise,
    val pricedAt: Instant,
    val card: RateCardInfo? = null,
    val packages: List<PackageQuoteLine> = emptyList(),
)

/** Why a test on a list can't be quoted. */
enum class QuoteProblem(
    /** The code a problem's field error gives for it. */
    val code: String,
) {
    /** The lab has no such test with an active version. */
    NOT_ORDERABLE("NotOrderable"),

    /** The test has no price in effect on the card, nor at the walk-in rate where the card allows it. */
    NOT_PRICED("NotPriced"),

    /** The test is on the list already, or in a package on it; or the package shares a test with an earlier one. */
    DUPLICATE("Duplicate"),
}

/** A quote, or why it can't be given. */
sealed interface QuoteResult {
    data class Priced(
        val quote: Quote,
    ) : QuoteResult

    /** Some tests or packages on the list can't be quoted, by their place in their list. */
    data class Refused(
        val problems: Map<Int, QuoteProblem>,
        val packageProblems: Map<Int, QuoteProblem> = emptyMap(),
    ) : QuoteResult

    /** The list comes to more than [Pricing.MAX_TESTS] tests, counting each package's. */
    data object TooManyTests : QuoteResult

    /** The lab has no such card, or it is retired. */
    data object CardUnavailable : QuoteResult
}

/**
 * Prices tests and packages for the modules that order and bill them (ADR-038, ADR-051). It checks no
 * permission: the use case calling it has checked its own, and refuses the list in its own words.
 */
interface Pricing {
    /**
     * [tests] and [packages], at least one of either and each list at most [MAX_TESTS] long, at the
     * prices in effect now on [card], or at the walk-in rate when it is null, a line for each in
     * the same order.
     */
    fun quote(
        tests: List<TestId>,
        card: RateCardId? = null,
        packages: List<PackageId> = emptyList(),
    ): QuoteResult

    /** The lab's rate card [id], other than the walk-in card, or null when it has none such. */
    fun card(id: RateCardId): RateCardInfo?

    /** The lab's rate cards other than the walk-in card, active or retired, by name. */
    fun cards(): List<RateCardInfo>

    companion object {
        /** The most tests one quote, or one visit, prices, counting each package's. */
        const val MAX_TESTS = 50
    }
}
