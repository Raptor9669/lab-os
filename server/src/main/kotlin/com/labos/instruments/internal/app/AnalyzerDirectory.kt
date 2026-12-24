package com.labos.instruments.internal.app

import com.labos.instruments.AnalyzerCode
import com.labos.instruments.AnalyzerId
import com.labos.instruments.AnalyzerSummary
import com.labos.instruments.Analyzers
import com.labos.instruments.MeasuredParameter
import com.labos.instruments.internal.db.AnalyzerMappingRepository
import com.labos.instruments.internal.db.AnalyzerRepository
import com.labos.instruments.internal.domain.AnalyzerStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** [Analyzers], from the lab's analyzers and their approved mappings. */
@Service
internal class AnalyzerDirectory(
    private val analyzers: AnalyzerRepository,
    private val mappings: AnalyzerMappingRepository,
) : Analyzers {
    @Transactional(readOnly = true)
    override fun find(ids: Collection<AnalyzerId>): Map<AnalyzerId, AnalyzerSummary> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            analyzers.findAll(ids).associate { analyzer ->
                analyzer.id to
                    AnalyzerSummary(analyzer.id, analyzer.settings.name, analyzer.siteId, analyzer.status == AnalyzerStatus.RETIRED)
            }
        }

    @Transactional(readOnly = true)
    override fun measures(
        analyzer: AnalyzerId,
    ): Set<MeasuredParameter> = codes(analyzer).values.flatten().mapTo(mutableSetOf()) { it.parameter }

    @Transactional(readOnly = true)
    override fun codes(analyzer: AnalyzerId): Map<String, List<AnalyzerCode>> =
        mappings
            .approved(listOf(analyzer))[analyzer]
            .orEmpty()
            .groupBy({ it.code }) { AnalyzerCode(MeasuredParameter(it.testId, it.parameterCode), it.unit, it.unitSpellings) }
}
