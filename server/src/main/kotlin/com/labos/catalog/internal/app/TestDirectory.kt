package com.labos.catalog.internal.app

import com.labos.catalog.OrderableTest
import com.labos.catalog.TestId
import com.labos.catalog.TestVersionDetails
import com.labos.catalog.TestVersionId
import com.labos.catalog.Tests
import com.labos.catalog.Tube
import com.labos.catalog.internal.db.BaseTestRepository
import com.labos.catalog.internal.db.TestRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The lab's orderable tests and what each version measures, for other modules (catalog's public API). */
@Service
internal class TestDirectory(
    private val tests: TestRepository,
    private val baseTests: BaseTestRepository,
) : Tests {
    @Transactional(readOnly = true)
    override fun orderable(): List<OrderableTest> = tests.activeVersions()

    @Transactional(readOnly = true)
    override fun orderable(ids: Collection<TestId>): Map<TestId, OrderableTest> =
        if (ids.isEmpty()) emptyMap() else tests.activeVersions(ids.map { it.value }).associateBy { it.id }

    @Transactional(readOnly = true)
    override fun tubes(versions: Collection<TestVersionId>): Map<TestVersionId, Tube> =
        if (versions.isEmpty()) emptyMap() else tests.tubes(versions.map { it.value })

    @Transactional(readOnly = true)
    override fun versions(versions: Collection<TestVersionId>): Map<TestVersionId, TestVersionDetails> {
        if (versions.isEmpty()) return emptyMap()
        val found = tests.versions(versions.map { it.value })
        val units = baseTests.findByCodes(found.flatMap { (_, version) -> version.content.parameters.map { it.baseTest } }.toSet())
        return found.associate { (code, version) ->
            TestVersionId(version.id) to
                TestVersionDetails(
                    id = TestVersionId(version.id),
                    testId = TestId(version.testId),
                    testCode = code,
                    name = version.content.name,
                    department = version.content.department,
                    method = version.content.method,
                    sensitive = version.content.sensitive,
                    parameters =
                        version.content.parameters.map { parameter ->
                            TestVersionDetails.Parameter(
                                code = parameter.code,
                                name = parameter.name,
                                unit = units[parameter.baseTest]?.unit,
                                decimals = parameter.decimals,
                                ranges =
                                    parameter.ranges.map {
                                        TestVersionDetails.Range(
                                            it.sex,
                                            it.ageFromDays,
                                            it.ageToDays,
                                            it.low,
                                            it.high,
                                            it.source,
                                            it.criticalLow,
                                            it.criticalHigh,
                                        )
                                    },
                                answers = parameter.answers.map { TestVersionDetails.Answer(it.label, it.abnormal) },
                                narrative = parameter.narrative,
                                delta =
                                    parameter.delta?.let {
                                        TestVersionDetails.Delta(it.maxChange, it.maxPercent, it.withinDays, it.source)
                                    },
                                calculation = parameter.calculation?.let { TestVersionDetails.Calculation(it.formula, it.source) },
                            )
                        },
                )
        }
    }
}
