package com.labos.quality.internal.app

import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.quality.QcSubject
import com.labos.quality.events.QcViolationRaised
import com.labos.quality.internal.db.PastPoint
import com.labos.quality.internal.db.QcRunRepository
import com.labos.quality.internal.db.QcSetupRepository
import com.labos.quality.internal.domain.Deviation
import com.labos.quality.internal.domain.QcMaterial
import com.labos.quality.internal.domain.QcPoint
import com.labos.quality.internal.domain.QcRun
import com.labos.quality.internal.domain.QcTarget
import com.labos.quality.internal.domain.QcValue
import com.labos.quality.internal.domain.QcViolation
import com.labos.quality.internal.domain.RunStatus
import com.labos.quality.internal.domain.Westgard
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant

/** A value of a run with its material and target, and how far it is from the target's mean. */
internal data class RunValue(
    val material: QcMaterial,
    val target: QcTarget,
    val value: BigDecimal,
) {
    val point = QcPoint(material.id, material.level, Deviation(value, target.mean, target.sd))
}

/**
 * Records a QC run, entered or read from an analyzer (REQ-QUAL-003, REQ-QUAL-013): checks its values
 * against the Westgard rules the test uses, and raises a rejected run's violation. The caller holds
 * the subject's lock and has checked who may record.
 */
@Service
internal class QcRunRecorder(
    private val setup: QcSetupRepository,
    private val runs: QcRunRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** Records the run of [subject] at [runAt] with [entered], which [by] entered, or an analyzer sent when it is null. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun record(
        subject: QcSubject,
        runAt: Instant,
        entered: List<RunValue>,
        by: UserId?,
    ): RecordedRun {
        val rules = setup.ruleSet(subject.testId).rules
        val afresh = runs.countedAfreshFrom(subject, runAt)
        val values =
            entered.groupBy { it.target.parameterCode }.flatMap { (parameter, ofParameter) ->
                val inRun = ofParameter.sortedWith(compareBy({ it.material.level }, { it.material.name }, { it.material.lot }))
                val before = runs.history(subject, parameter, afresh, runAt, HISTORY)
                val together = if (by == null) runTogether(before, inRun, runAt) else emptyList()
                val failed = Westgard.check(inRun.map { it.point }, before.map { it.point }, rules, together)
                inRun.zip(failed) { each, broken ->
                    QcValue(
                        materialId = each.material.id,
                        level = each.material.level,
                        parameterCode = parameter,
                        value = each.value,
                        target = each.target,
                        z = each.point.deviation.z,
                        rules = broken,
                    )
                }
            }
        val status = RunStatus.of(values.flatMap { it.rules })
        val run = QcRun(Ids.new(), subject.analyzerId, subject.testId, runAt, status, clock.nowMicros(), by, values)
        runs.insert(run)
        auditLog.record(
            AuditEntry(
                "quality.qc-run.recorded",
                RecordQcRuns.RUN,
                run.id,
                Purpose.QUALITY,
                mapOf(
                    "analyzer" to run.analyzerId.value,
                    "test" to run.testId.value,
                    "status" to run.status,
                    "values" to values.size,
                    "fromAnalyzer" to run.fromAnalyzer,
                ),
            ),
        )
        return RecordedRun(checkNotNull(runs.find(run.id)), if (run.status == RunStatus.REJECTED) raise(run) else null)
    }

    /**
     * The last value of each other material the analyzer ran just before, which count as in this run:
     * an analyzer may send each level in a message of its own.
     */
    private fun runTogether(
        before: List<PastPoint>,
        inRun: List<RunValue>,
        runAt: Instant,
    ): List<QcPoint> {
        val own = inRun.map { it.material.id }.toSet()
        return before
            .filter { it.fromAnalyzer && it.point.materialId !in own && QcRun.together(it.runAt, runAt) }
            .groupBy { it.point.materialId }
            .map { (_, values) -> values.last().point }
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
                action = null,
                resolution = null,
                version = 1,
            )
        runs.insertViolation(violation)
        auditLog.record(
            AuditEntry(
                "quality.qc-violation.raised",
                ResolveQcViolations.VIOLATION,
                violation.id,
                Purpose.QUALITY,
                mapOf("run" to run.id, "rules" to violation.rules.size),
            ),
        )
        events.publishEvent(QcViolationRaised(Ids.new(), TenantContext.current(), run.recordedAt, violation.id, run.analyzerId, run.testId))
        return violation
    }

    private companion object {
        /** The values of each material before a run that the rules look at: as many as 10x needs. */
        const val HISTORY = 10
    }
}
