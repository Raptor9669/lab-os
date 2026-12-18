package com.labos.reporting.internal.app

import com.labos.quality.PrintedTest
import com.labos.quality.PrintedTestQuery
import com.labos.quality.PrintedValue
import com.labos.quality.PrintedValues
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.domain.ReportModel
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper

/**
 * What signed reports printed, for `quality`'s LIS verification (ADR-085): read from the render model
 * each version was signed from (ADR-077), which is what its PDF shows.
 */
@Service
internal class PrintedValuesForQuality(
    private val versions: ReportVersionRepository,
    private val mapper: JsonMapper,
) : PrintedValues {
    @Transactional(readOnly = true)
    override fun printed(tests: Collection<PrintedTestQuery>): Map<PrintedTestQuery, PrintedTest> {
        val models = versions.printedModels(tests.map { it.visitId }.toSet()).groupBy { it.visitId }
        return tests
            .mapNotNull { query ->
                // Latest version first: the first that printed the test is the one that stands.
                models[query.visitId].orEmpty().firstNotNullOfOrNull { printed ->
                    val model = mapper.readValue(printed.model, ReportModel::class.java)
                    model.tests
                        .firstOrNull { it.sampleId == query.sampleId && it.name == query.testName }
                        ?.let { test ->
                            PrintedTest(
                                reportVersion = printed.number,
                                signedAt = printed.signedAt,
                                values = test.lines.associate { it.name to PrintedValue(it.value, it.unit) },
                            )
                        }
                }?.let { query to it }
            }.toMap()
    }
}
