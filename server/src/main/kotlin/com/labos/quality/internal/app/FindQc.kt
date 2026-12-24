package com.labos.quality.internal.app

import com.labos.catalog.OrderableTest
import com.labos.catalog.TestId
import com.labos.catalog.Tests
import com.labos.instruments.AnalyzerId
import com.labos.instruments.AnalyzerSummary
import com.labos.instruments.Analyzers
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.todayInIst
import com.labos.quality.QcSubject
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.db.ChartPoint
import com.labos.quality.internal.db.QcReadingRepository
import com.labos.quality.internal.db.QcRunRepository
import com.labos.quality.internal.db.QcSetupRepository
import com.labos.quality.internal.domain.InvalidPeriod
import com.labos.quality.internal.domain.QcControlId
import com.labos.quality.internal.domain.QcMaterial
import com.labos.quality.internal.domain.QcReading
import com.labos.quality.internal.domain.QcRequirement
import com.labos.quality.internal.domain.QcRuleSet
import com.labos.quality.internal.domain.QcRun
import com.labos.quality.internal.domain.QcTarget
import com.labos.quality.internal.domain.QcViolation
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/** The names a QC record shows: its analyzer's, its test's while it has an active version, and its materials'. */
internal data class QcNames(
    val analyzers: Map<AnalyzerId, AnalyzerSummary>,
    val tests: Map<TestId, OrderableTest>,
    /** The name of each parameter of each test's active version, by its code. */
    val parameters: Map<TestId, Map<String, String>>,
    val materials: Map<UUID, QcMaterial>,
)

/** A run as staff see it, with the violation it raised. */
internal data class RunRecord(
    val run: QcRun,
    val violation: QcViolation?,
)

/** A violation as staff see it, with the run that raised it. */
internal data class ViolationRecord(
    val violation: QcViolation,
    val run: QcRun,
)

/** The Levey-Jennings chart of a parameter of a test on an analyzer with a material, over a period. */
internal data class LeveyJennings(
    val subject: QcSubject,
    val parameterCode: String,
    val material: QcMaterial,
    val from: LocalDate,
    val to: LocalDate,
    val points: List<ChartPoint>,
)

/** A page of QC records and the names they show. */
internal data class Named<T>(
    val items: T,
    val names: QcNames,
)

/**
 * What staff see of internal QC (ADR-083): materials, targets, rules, runs, violations and the
 * Levey-Jennings charts, of the analyzers at the sites they work at.
 */
@Service
internal class FindQc(
    private val policy: Policy,
    private val setup: QcSetupRepository,
    private val runs: QcRunRepository,
    private val readings: QcReadingRepository,
    private val analyzers: Analyzers,
    private val tests: Tests,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun materials(retired: Boolean): List<QcMaterial> {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        return setup.materials(retired)
    }

    /** The current targets of the analyzers the staff member sees, of [analyzer] and [test] when given. */
    @Transactional(readOnly = true)
    fun targets(
        analyzer: AnalyzerId?,
        test: TestId?,
    ): Named<List<QcTarget>> {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        val all = setup.currentTargets(analyzer, test)
        val names = namesOf(all.map { it.analyzerId }, all.map { it.testId }, all.map { it.materialId })
        return Named(all.filter { it.analyzerId in names.analyzers }, names)
    }

    /** [target] with the names it shows. */
    @Transactional(readOnly = true)
    fun named(target: QcTarget): Named<QcTarget> {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        return Named(target, namesOf(listOf(target.analyzerId), listOf(target.testId), listOf(target.materialId)))
    }

    @Transactional(readOnly = true)
    fun ruleSet(test: TestId): QcRuleSet {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        if (tests.approved(listOf(test)).isEmpty()) throw ResourceNotFound("test")
        return setup.ruleSet(test)
    }

    /** What the lab does with results measured without QC that passed (REQ-QUAL-017). */
    @Transactional(readOnly = true)
    fun requirement(): QcRequirement {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        return setup.requirement()
    }

    /** [subject]'s latest runs, latest first. */
    @Transactional(readOnly = true)
    fun runs(subject: QcSubject): Named<List<RunRecord>> {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        seen(subject.analyzerId)
        val latest = runs.latest(subject, LATEST_RUNS)
        val violations = runs.violationsOf(latest.map { it.id })
        return Named(latest.map { RunRecord(it, violations[it.id]) }, namesOfRuns(latest))
    }

    @Transactional(readOnly = true)
    fun run(id: UUID): Named<RunRecord> {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        val run = runs.find(id)?.takeIf { visible(it.analyzerId) } ?: throw ResourceNotFound("qc-run")
        return Named(RunRecord(run, runs.violationsOf(listOf(run.id))[run.id]), namesOfRuns(listOf(run)))
    }

    /** The open violations, oldest first, or the latest resolved ones. */
    @Transactional(readOnly = true)
    fun violations(open: Boolean): Named<Listing<ViolationRecord>> {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        val shown = Listing.first(LATEST_VIOLATIONS) { runs.violations(open, it) }.map { all -> all.filter { visible(it.analyzerId) } }
        val byRun = runs.findAll(shown.items.map { it.runId })
        return Named(shown.map { items -> items.map { ViolationRecord(it, byRun.getValue(it.runId)) } }, namesOfRuns(byRun.values))
    }

    @Transactional(readOnly = true)
    fun violation(id: UUID): Named<ViolationRecord> {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        val violation = runs.findViolation(id)?.takeIf { visible(it.analyzerId) } ?: throw ResourceNotFound("qc-violation")
        val run = checkNotNull(runs.find(violation.runId))
        return Named(ViolationRecord(violation, run), namesOfRuns(listOf(run)))
    }

    /** The Levey-Jennings chart from [from] to [to], days in India, the last 30 days by default (REQ-QUAL-006). */
    @Transactional(readOnly = true)
    fun leveyJennings(
        subject: QcSubject,
        parameterCode: String,
        materialId: UUID,
        from: LocalDate?,
        to: LocalDate?,
    ): Named<LeveyJennings> {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        seen(subject.analyzerId)
        val last = to ?: clock.todayInIst()
        val first = from ?: last.minusDays(DEFAULT_DAYS - 1)
        if (first.isAfter(last) || ChronoUnit.DAYS.between(first, last) >= MAX_DAYS) {
            throw InvalidPeriod(listOf(FieldError("from", "Range")))
        }
        val material = setup.findMaterials(listOf(materialId))[materialId] ?: throw ResourceNotFound("qc-material")
        val points =
            runs.chart(
                subject,
                parameterCode,
                materialId,
                first.atStartOfDay(IST).toInstant(),
                last.plusDays(1).atStartOfDay(IST).toInstant(),
                MAX_POINTS,
            )
        val names = namesOf(listOf(subject.analyzerId), listOf(subject.testId), listOf(materialId))
        return Named(LeveyJennings(subject, parameterCode, material, first, last, points), names)
    }

    /** The control IDs in use on the analyzers the staff member sees, by analyzer and sample ID (ADR-123). */
    @Transactional(readOnly = true)
    fun controls(): Named<List<QcControlId>> {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        val all = readings.controls()
        val names = namesOf(all.map { it.analyzerId }, emptyList(), all.map { it.materialId })
        val seen = all.filter { it.analyzerId in names.analyzers }
        return Named(seen.sortedWith(compareBy({ names.nameOf(it.analyzerId) }, { it.sampleId })), names)
    }

    /** The latest QC values from the analyzers the staff member sees that wait to be recorded, latest first. */
    @Transactional(readOnly = true)
    fun waiting(): Named<Listing<QcReading>> {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        val all = Listing.first(LATEST_WAITING, readings::waiting)
        val names = namesOf(all.items.map { it.analyzerId }, emptyList(), emptyList())
        return Named(all.map { items -> items.filter { it.analyzerId in names.analyzers } }, names)
    }

    /** [reading] with the names it shows. */
    @Transactional(readOnly = true)
    fun named(reading: QcReading): Named<QcReading> {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        return Named(reading, namesOf(listOf(reading.analyzerId), emptyList(), emptyList()))
    }

    private fun QcNames.nameOf(analyzer: AnalyzerId): String = analyzers.getValue(analyzer).name

    private fun seen(analyzer: AnalyzerId) {
        if (!visible(analyzer)) throw ResourceNotFound("analyzer")
    }

    private fun visible(analyzer: AnalyzerId): Boolean =
        analyzers.find(listOf(analyzer))[analyzer]?.let { policy.allows(QualityPermissions.VIEW, it.siteId) } == true

    private fun namesOfRuns(runs: Collection<QcRun>): QcNames =
        namesOf(runs.map { it.analyzerId }, runs.map { it.testId }, runs.flatMap { run -> run.values.map { it.materialId } })

    private fun namesOf(
        analyzerIds: Collection<AnalyzerId>,
        testIds: Collection<TestId>,
        materialIds: Collection<UUID>,
    ): QcNames {
        val seen = analyzers.find(analyzerIds.toSet()).filterValues { policy.allows(QualityPermissions.VIEW, it.siteId) }
        val orderable = tests.approved(testIds.toSet())
        val versions = tests.versions(orderable.values.map { it.versionId })
        val parameters =
            orderable.mapValues { (_, test) -> versions[test.versionId]?.parameters.orEmpty().associate { it.code to it.name } }
        return QcNames(seen, orderable, parameters, setup.findMaterials(materialIds.toSet()))
    }

    private companion object {
        const val LATEST_RUNS = 50
        const val LATEST_VIOLATIONS = 200
        const val LATEST_WAITING = 500
        const val DEFAULT_DAYS = 30L
        const val MAX_DAYS = 93L
        const val MAX_POINTS = 1000
    }
}
