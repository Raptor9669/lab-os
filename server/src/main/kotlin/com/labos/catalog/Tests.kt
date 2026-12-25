package com.labos.catalog

import com.labos.platform.Department
import java.math.BigDecimal

/** A test with an active version, which an order points at (ADR-037). */
data class OrderableTest(
    val id: TestId,
    val code: String,
    /** The active version's name. */
    val name: String,
    val versionId: TestVersionId,
    val versionNumber: Int,
    /** What the patient does before the sample is taken; null for nothing. */
    val preparation: String? = null,
    /** When the sample is taken, such as fasting; null when it doesn't matter. */
    val timing: CollectionTiming? = null,
)

/** Whom a reference range applies to. A patient whose sex is recorded as other gets [ANY] only. */
enum class RangeSex(
    val code: String,
) {
    ANY("any"),
    FEMALE("female"),
    MALE("male"),
    ;

    /** Whether one patient could fall under both: [ANY] meets either sex. */
    fun meets(other: RangeSex): Boolean = this == ANY || other == ANY || this == other

    companion object {
        fun fromCode(code: String): RangeSex? = entries.firstOrNull { it.code == code }
    }
}

/**
 * The trimester of pregnancy a reference range is for (ADR-110). Which weeks each one covers is the
 * results module's rule; the catalogue only names it.
 */
enum class Trimester(
    val code: String,
) {
    FIRST("first"),
    SECOND("second"),
    THIRD("third"),
    ;

    companion object {
        fun fromCode(code: String): Trimester? = entries.firstOrNull { it.code == code }
    }
}

/** What a sample is kept at on its way to the lab; the fridge is 2–8 °C. */
enum class SampleTemperature(
    val code: String,
) {
    ROOM("room"),
    FRIDGE("fridge"),
    FROZEN("frozen"),
    ;

    companion object {
        fun fromCode(code: String): SampleTemperature? = entries.firstOrNull { it.code == code }
    }
}

/**
 * How many hours after collection a test's sample still gives a reliable result, at each temperature
 * (plan §3.3, ADR-111), with the source. A temperature without hours isn't one to keep it at.
 */
data class SampleStability(
    val hours: Map<SampleTemperature, Int>,
    val source: String,
) {
    init {
        require(hours.isNotEmpty()) { "A stability limit is for a temperature" }
    }

    /** The fewest hours at any temperature, which hold when nobody recorded the temperature. */
    val tightest: Int get() = hours.values.min()
}

/**
 * A version of a test as the modules that import and record its results see it: what it measures,
 * in which unit, to how many decimals, and against which reference ranges. A version never changes
 * once approved, so what it says can be relied on for every result recorded against it.
 */
data class TestVersionDetails(
    val id: TestVersionId,
    val testId: TestId,
    val testCode: String,
    val name: String,
    /** The department, which decides who signs its reports (ADR-047); null in a version approved before tests named one. */
    val department: Department?,
    val method: String?,
    val parameters: List<Parameter>,
    /** A sensitive test, whose report is never sent by WhatsApp or SMS on its own (plan §3.5, ADR-050). */
    val sensitive: Boolean = false,
    /** What it is measured in, as the base catalogue names it, such as `Plasma specimen`: one, but for a test on several. */
    val specimens: List<String> = emptyList(),
    /** When its sample is taken, such as fasting (ADR-130); null when any time will do. */
    val timing: CollectionTiming? = null,
    /** What every report of it says under its values (ADR-131); null for nothing. */
    val reportComment: String? = null,
) {
    /** One analyte the version measures, by its code within the test. */
    data class Parameter(
        val code: String,
        val name: String,
        /** The UCUM unit; null for a parameter reported as text, such as a blood group. */
        val unit: String?,
        /** The decimals a value is reported to; set exactly when there is a [unit]. */
        val decimals: Int?,
        /** The reference ranges, of which at most one applies to any patient (REQ-CATL-005). */
        val ranges: List<Range>,
        /** The answers a value must be one of, in order; empty for a parameter entered otherwise (ADR-067). */
        val answers: List<Answer> = emptyList(),
        /** Whether the value is a narrative of several lines, such as a smear's findings. */
        val narrative: Boolean = false,
        /** How much a value may change from the patient's last before it is looked at (ADR-070); null for no check. */
        val delta: Delta? = null,
        /** How the value is worked out from other parameters (ADR-071); null for one measured or entered. */
        val calculation: Calculation? = null,
        /** The tests its value may call for (ADR-112). */
        val reflexes: List<Reflex> = emptyList(),
        /** The unit reports print the value in, in place of [unit] (ADR-114); null to print [unit]. */
        val displayUnit: DisplayUnit? = null,
        /** What a value can't be beyond, whoever the patient is (ADR-160); null for no check. */
        val possible: Possible? = null,
    )

    /** The lowest and highest value a parameter can have in anyone, either of which may be open, with their [source] (ADR-160). */
    data class Possible(
        val low: BigDecimal?,
        val high: BigDecimal?,
        val source: String,
    )

    /**
     * A reflex rule (ADR-112): the test to add when the value is flagged outside its range or an
     * abnormal answer ([abnormal]), or is under [below] or over [above], with its [source].
     */
    data class Reflex(
        val test: TestId,
        val abnormal: Boolean,
        val below: BigDecimal?,
        val above: BigDecimal?,
        val source: String,
    )

    /** A calculated parameter's [formula] and its [source], approved with the version (ADR-071). */
    data class Calculation(
        val formula: Formula,
        val source: String,
    )

    /**
     * A delta rule: the largest change from the patient's last value in [withinDays], in the
     * parameter's unit or as a percent of the last value, either or both, with its [source].
     */
    data class Delta(
        val maxChange: BigDecimal?,
        val maxPercent: Int?,
        val withinDays: Int,
        val source: String,
    )

    /** An answer of an answer list, and whether the pathologist marked it abnormal. */
    data class Answer(
        val label: String,
        val abnormal: Boolean,
    )

    /**
     * A reference range: for a sex, an age band in days and, when it names one, a trimester of
     * pregnancy, with its limits, either of which may be open, and its source.
     */
    data class Range(
        val sex: RangeSex,
        val ageFromDays: Int,
        /** The day of age the range no longer applies from; null for no end. */
        val ageToDays: Int?,
        val low: BigDecimal?,
        val high: BigDecimal?,
        val source: String,
        /** Below it a value is critical-low, and above [criticalHigh] critical-high (ADR-068); null for none. */
        val criticalLow: BigDecimal? = null,
        val criticalHigh: BigDecimal? = null,
        /** The trimester it is for; null for a range that says nothing of pregnancy (ADR-110). */
        val trimester: Trimester? = null,
    )
}

/**
 * The current lab's tests, for the modules that price, order, collect and test them. It checks no
 * permission: the use case calling it has checked its own.
 */
interface Tests {
    /** Every test in use with an active version, by code: those that can be priced and ordered. */
    fun orderable(): List<OrderableTest>

    /** Of [ids], those in use with an active version, by ID. */
    fun orderable(ids: Collection<TestId>): Map<TestId, OrderableTest>

    /**
     * Every test with an active version, by code, retired ones too: for work on tests already ordered,
     * such as their QC, their analyzer or a range found wrong (ADR-148).
     */
    fun approved(): List<OrderableTest>

    /** Of [ids], those with an active version, retired ones too, by ID. */
    fun approved(ids: Collection<TestId>): Map<TestId, OrderableTest>

    /** The tube of each of [versions], which orders point at; any version, active or not. */
    fun tubes(versions: Collection<TestVersionId>): Map<TestVersionId, Tube>

    /** When the sample of each of [versions] is taken, for those where it matters; any version, active or not (ADR-130). */
    fun timings(versions: Collection<TestVersionId>): Map<TestVersionId, CollectionTiming>

    /** What the patient does before the sample of each of [versions], for those that ask something (ADR-148). */
    fun preparations(versions: Collection<TestVersionId>): Map<TestVersionId, String>

    /** The stability limits of each of [versions] that has them; any version, active or not. */
    fun stability(versions: Collection<TestVersionId>): Map<TestVersionId, SampleStability>

    /** Each of [versions] the lab has, active or not, with what it measures. */
    fun versions(versions: Collection<TestVersionId>): Map<TestVersionId, TestVersionDetails>
}
