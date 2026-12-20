package com.labos.quality.internal.app

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.instruments.AnalyzerSummary
import com.labos.instruments.Analyzers
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.quality.QcSubject
import com.labos.quality.events.QcViolationRaised
import com.labos.quality.events.QcViolationResolved
import com.labos.quality.internal.QualityFeatures
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.db.QcRunRepository
import com.labos.quality.internal.db.QcSetupRepository
import com.labos.quality.internal.domain.AnalyzerRetired
import com.labos.quality.internal.domain.Deviation
import com.labos.quality.internal.domain.InvalidResolution
import com.labos.quality.internal.domain.InvalidRun
import com.labos.quality.internal.domain.MaterialUnusable
import com.labos.quality.internal.domain.PassingRunMissing
import com.labos.quality.internal.domain.QcMaterial
import com.labos.quality.internal.domain.QcPoint
import com.labos.quality.internal.domain.QcRun
import com.labos.quality.internal.domain.QcTarget
import com.labos.quality.internal.domain.QcValue
import com.labos.quality.internal.domain.QcViolation
import com.labos.quality.internal.domain.RunStatus
import com.labos.quality.internal.domain.TargetMissing
import com.labos.quality.internal.domain.ViolationResolved
import com.labos.quality.internal.domain.Westgard
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** A QC run, as a technologist entered it. */
internal data class RunForm(
    val analyzerId: AnalyzerId,
    val testId: TestId,
    val runAt: Instant,
    val values: List<ValueForm>,
)

/** A value of a run: the material and parameter it is of. */
internal data class ValueForm(
    val materialId: UUID,
    val parameterCode: String,
    val value: BigDecimal,
)

/** A run recorded, and the violation it raised, if it was rejected. */
internal data class RecordedRun(
    val run: QcRun,
    val violation: QcViolation?,
)

/**
 * QC runs and their violations (ADR-083): each run's values are compared with their targets and
 * checked against the Westgard rules the test uses (REQ-QUAL-003); a rejected run raises a
 * violation, which holds the test on the analyzer until its corrective action is recorded after a
 * run that passes and ran what failed (REQ-QUAL-005).
 */
@Service
internal class RecordQcRuns(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val setup: QcSetupRepository,
    private val runs: QcRunRepository,
    private val analyzers: Analyzers,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun record(form: RunForm): RecordedRun {
        entitlements.require(QualityFeatures.QC)
        policy.require(QualityPermissions.RECORD, Purpose.QUALITY)
        val analyzer = recordableAnalyzer(form.analyzerId)
        val now = clock.nowMicros()
        checkRun(form, now)
        val subject = QcSubject(analyzer.id, form.testId)
        runs.lock(subject)
        val targets = setup.currentTargets(analyzer.id, form.testId).associateBy { it.materialId to it.parameterCode }
        val materials = setup.findMaterials(form.values.map { it.materialId }.toSet())
        checkValues(form, materials, targets.keys)
        val rules = setup.ruleSet(form.testId).rules
        val values =
            form.values.groupBy { it.parameterCode }.flatMap { (parameter, entered) ->
                val inRun =
                    entered
                        .map { Entered(it, materials.getValue(it.materialId), targets.getValue(it.materialId to parameter)) }
                        .sortedWith(compareBy({ it.material.level }, { it.material.name }, { it.material.lot }))
                val failed = Westgard.check(inRun.map { it.point }, runs.history(subject, parameter, form.runAt, HISTORY), rules)
                inRun.zip(failed) { each, broken ->
                    QcValue(
                        materialId = each.form.materialId,
                        level = each.material.level,
                        parameterCode = parameter,
                        value = each.form.value,
                        target = each.target,
                        z = each.point.deviation.z,
                        rules = broken,
                    )
                }
            }
        val run = QcRun(Ids.new(), analyzer.id, form.testId, form.runAt, RunStatus.of(values.flatMap { it.rules }), now, actor(), values)
        runs.insert(run)
        auditLog.record(
            AuditEntry(
                "quality.qc-run.recorded",
                RUN,
                run.id,
                Purpose.QUALITY,
                mapOf("analyzer" to analyzer.id.value, "test" to form.testId.value, "status" to run.status, "values" to values.size),
            ),
        )
        return RecordedRun(checkNotNull(runs.find(run.id)), if (run.status == RunStatus.REJECTED) raise(run) else null)
    }

    /** Records [id]'s corrective action, seen at [version], once a later run showed the fault fixed (REQ-QUAL-005). */
    @Transactional
    fun resolve(
        id: UUID,
        version: Int,
        correctiveAction: String,
    ): QcViolation {
        entitlements.require(QualityFeatures.QC)
        policy.require(QualityPermissions.RESOLVE, Purpose.QUALITY)
        val action = correctiveActionOf(correctiveAction)
        val found = visibleViolation(id)
        val subject = QcSubject(found.analyzerId, found.testId)
        runs.lock(subject)
        val violation = checkNotNull(runs.lockViolation(id))
        if (!violation.open) throw ViolationResolved()
        if (violation.version != version) throw StaleVersion()
        val violated = checkNotNull(runs.find(violation.runId))
        val passing =
            runs.passedAfter(subject, violated.runAt, LATER_RUNS).firstOrNull { it.answers(violated) }?.id
                ?: throw PassingRunMissing()
        val now = clock.nowMicros()
        runs.resolve(violation, now, actor(), action, passing)
        auditLog.record(AuditEntry("quality.qc-violation.resolved", VIOLATION, id, Purpose.QUALITY, mapOf("resolvingRun" to passing)))
        events.publishEvent(QcViolationResolved(Ids.new(), TenantContext.current(), now, id, violation.analyzerId, violation.testId))
        return checkNotNull(runs.findViolation(id))
    }

    /** The analyzer [id], if the staff member records QC at its site and it isn't retired. */
    private fun recordableAnalyzer(id: AnalyzerId): AnalyzerSummary {
        val analyzer =
            analyzers.find(listOf(id))[id]?.takeIf { policy.allows(QualityPermissions.RECORD, it.siteId) }
                ?: throw ResourceNotFound("analyzer")
        if (analyzer.retired) throw AnalyzerRetired()
        return analyzer
    }

    /** Each value is of a material usable on the run's day in India, with a current target for its parameter. */
    private fun checkValues(
        form: RunForm,
        materials: Map<UUID, QcMaterial>,
        targets: Set<Pair<UUID, String>>,
    ) {
        val day = form.runAt.atZone(IST).toLocalDate()
        form.values.forEach { value ->
            val material = materials[value.materialId] ?: throw ResourceNotFound("qc-material")
            if (!material.usableOn(day)) throw MaterialUnusable()
            if ((value.materialId to value.parameterCode) !in targets) throw TargetMissing()
        }
    }

    private fun correctiveActionOf(text: String): String {
        val action = text.trim()
        val fits = action.isNotEmpty() && action.length <= QcViolation.MAX_CORRECTIVE_ACTION
        if (!fits || action.any { it.isISOControl() && it !in "\n\t" }) {
            throw InvalidResolution(listOf(FieldError("correctiveAction", "Size")))
        }
        return action
    }

    /** The violation [id], if the staff member resolves violations at its analyzer's site. */
    private fun visibleViolation(id: UUID): QcViolation {
        val found = runs.findViolation(id) ?: throw ResourceNotFound("qc-violation")
        val analyzer = analyzers.find(listOf(found.analyzerId))[found.analyzerId]
        if (analyzer == null || !policy.allows(QualityPermissions.RESOLVE, analyzer.siteId)) throw ResourceNotFound("qc-violation")
        return found
    }

    private fun raise(run: QcRun): QcViolation {
        val violation =
            QcViolation(
                id = Ids.new(),
                runId = run.id,
                analyzerId = run.analyzerId,
                testId = run.testId,
                rules = run.values.flatMap { it.rules }.filter { it.rejection }.toSet(),
                raisedAt = run.recordedAt,
                resolvedAt = null,
                resolvedBy = null,
                correctiveAction = null,
                resolvingRunId = null,
                version = 1,
            )
        runs.insertViolation(violation)
        auditLog.record(
            AuditEntry(
                "quality.qc-violation.raised",
                VIOLATION,
                violation.id,
                Purpose.QUALITY,
                mapOf(
                    "run" to run.id,
                    "rules" to violation.rules.size,
                ),
            ),
        )
        events.publishEvent(QcViolationRaised(Ids.new(), TenantContext.current(), run.recordedAt, violation.id, run.analyzerId, run.testId))
        return violation
    }

    private fun checkRun(
        form: RunForm,
        now: Instant,
    ) {
        val errors =
            buildList {
                if (form.runAt.isAfter(now.plus(CLOCK_SKEW))) add(FieldError("runAt", "Future"))
                if (form.runAt.isBefore(now.minus(OLDEST_RUN))) add(FieldError("runAt", "Past"))
                if (form.values.isEmpty() || form.values.size > QcRun.MAX_VALUES) add(FieldError("readings", "Size"))
                if (form.values.map { it.materialId to it.parameterCode }.toSet().size !=
                    form.values.size
                ) {
                    add(FieldError("readings", "Duplicate"))
                }
                form.values.forEachIndexed { index, value ->
                    if (!ManageQcSetup.fits(value.value)) add(FieldError("readings[$index].value", "Digits"))
                }
            }
        if (errors.isNotEmpty()) throw InvalidRun(errors)
    }

    private fun actor() = checkNotNull(ActorContext.current().userId) { "Staff record QC" }

    /** A value of the run with its material and target, and how far it is from the target's mean. */
    private data class Entered(
        val form: ValueForm,
        val material: QcMaterial,
        val target: QcTarget,
    ) {
        val point = QcPoint(material.id, material.level, Deviation(form.value, target.mean, target.sd))
    }

    companion object {
        const val RUN = "quality.qc-run"
        const val VIOLATION = "quality.qc-violation"

        /** The values of each material before a run that the rules look at: as many as 10x needs. */
        const val HISTORY = 10

        /** The passing runs after a rejected one that are looked through for one that ran what failed. */
        const val LATER_RUNS = 50

        /** How far ahead of the server's clock a run's time may be, for a PC's clock a little fast. */
        val CLOCK_SKEW: Duration = Duration.ofMinutes(5)

        /** How long ago a run may have been, for runs entered after a downtime. */
        val OLDEST_RUN: Duration = Duration.ofDays(31)
    }
}
