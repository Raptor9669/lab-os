package com.labos.instruments

import com.labos.catalog.TestId
import com.labos.platform.SiteId

/** An analyzer as other modules see it: its name, its site, and whether it is retired. */
data class AnalyzerSummary(
    val id: AnalyzerId,
    val name: String,
    val siteId: SiteId,
    val retired: Boolean,
)

/** A parameter of one of the lab's tests, by its code within the test, that an analyzer measures. */
data class MeasuredParameter(
    val testId: TestId,
    val parameterCode: String,
)

/** What one of an analyzer's codes is mapped to: a parameter, its unit, and the analyzer's approved spellings of the unit. */
data class AnalyzerCode(
    val parameter: MeasuredParameter,
    val unit: String?,
    val unitSpellings: List<String> = emptyList(),
) {
    /** The unit a value sent in [units] is in: the parameter's for one of its approved spellings (ADR-144). */
    fun unitOf(units: String): String = if (unit != null && units in unitSpellings) unit else units
}

/**
 * The lab's analyzers, for the module that checks their quality control (ADR-083). It checks no
 * permission: the use case calling it has checked its own.
 */
interface Analyzers {
    /** Each of [ids] the lab has, retired or not. */
    fun find(ids: Collection<AnalyzerId>): Map<AnalyzerId, AnalyzerSummary>

    /** What [analyzer] measures, by its approved mappings (ADR-043). */
    fun measures(analyzer: AnalyzerId): Set<MeasuredParameter>

    /**
     * What each of [analyzer]'s codes measures, by its approved mappings: a parameter of one test, or of
     * several, such as one done fasting and after a meal (ADR-144).
     */
    fun codes(analyzer: AnalyzerId): Map<String, List<AnalyzerCode>>
}
