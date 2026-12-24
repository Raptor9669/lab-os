package com.labos.platform

import java.time.Period

/**
 * The retention schedule of plan §4.7: how long each kind of record is kept, and the law or need
 * behind it (ADR-033). The retention engine applies it (ADR-115), and it tells a patient asking for
 * erasure why a record is kept. Each text comes in the patients' languages, English always.
 */
interface RetentionSchedule {
    /** Every entry, in the schedule's order. */
    val entries: List<RetentionEntry>

    fun entry(key: String): RetentionEntry? = entries.firstOrNull { it.key == key }

    /** How long records of [key] are kept from their making; the schedule must give a fixed period for it. */
    fun keptFor(key: String): Period =
        checkNotNull(entry(key)?.keptFor) { "The retention schedule gives no fixed period for $key" }
}

/** One kind of record in the schedule. */
data class RetentionEntry(
    val key: String,
    /** Whether the records hold a patient's personal data, so an erasure request can meet them. */
    val aboutPatients: Boolean,
    /** Whether counsel and the quality manager have confirmed the period and its basis (plan §4.7). */
    val confirmed: Boolean,
    /** What the records are, by language. */
    val record: Map<String, String>,
    /** How long they are kept, by language. */
    val period: Map<String, String>,
    /** The law or need that sets the period, by language. */
    val basis: Map<String, String>,
    /**
     * The period as a duration, where it is a fixed one from the record's making, such as `P10Y`:
     * what write-once storage keeps a record for (ADR-048). Absent where the period depends on
     * something else, such as a case ending.
     */
    val keptFor: Period? = null,
) {
    fun recordIn(language: String): String = record[language] ?: record.getValue(DEFAULT_LANGUAGE)

    fun periodIn(language: String): String = period[language] ?: period.getValue(DEFAULT_LANGUAGE)

    fun basisIn(language: String): String = basis[language] ?: basis.getValue(DEFAULT_LANGUAGE)

    companion object {
        const val DEFAULT_LANGUAGE = "en"
    }
}
