package com.labos.catalog

/** When a test's sample is taken, for a test where it matters (ADR-130): fasting, or 120 minutes after a meal. */
data class CollectionTiming(
    val moment: CollectionMoment,
    /** Minutes since the meal or the dose; set exactly when the [moment] counts from one. */
    val minutesAfter: Int? = null,
) : Comparable<CollectionTiming> {
    init {
        require((minutesAfter != null) == moment.counted) { "Minutes go with a moment counted from a meal or a dose" }
    }

    /** By the order they come in a visit: before anything is taken, then by how long after. */
    override fun compareTo(other: CollectionTiming): Int = compareValuesBy(this, other, { it.moment }, { it.minutesAfter ?: 0 })

    companion object {
        /** The timing kept as [moment]'s code and [minutesAfter]; null for none. */
        fun stored(
            moment: String?,
            minutesAfter: Int?,
        ): CollectionTiming? = moment?.let { CollectionTiming(checkNotNull(CollectionMoment.fromCode(it)), minutesAfter) }
    }
}

/** The moments a sample may be asked for at, in the order they come in a visit. */
enum class CollectionMoment(
    val code: String,
    /** Whether it is some minutes after a meal or a dose. */
    val counted: Boolean,
) {
    FASTING("fasting", counted = false),

    /** Just before the next dose of a medicine, as for a trough level. */
    BEFORE_DOSE("before-dose", counted = false),
    AFTER_MEAL("after-meal", counted = true),

    /** After a dose of a medicine, or a drink given for the test, such as glucose. */
    AFTER_DOSE("after-dose", counted = true),
    ;

    companion object {
        fun fromCode(code: String): CollectionMoment? = entries.firstOrNull { it.code == code }
    }
}
