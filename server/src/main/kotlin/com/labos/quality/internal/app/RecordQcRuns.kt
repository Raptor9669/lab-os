package com.labos.quality.internal.app

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.instruments.AnalyzerSummary
import com.labos.instruments.Analyzers
import com.labos.platform.ActorContext
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import com.labos.quality.QcSubject
import com.labos.quality.internal.QualityFeatures
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.db.QcRunRepository
import com.labos.quality.internal.db.QcSetupRepository
import com.labos.quality.internal.domain.AnalyzerRetired
import com.labos.quality.internal.domain.InvalidRun
import com.labos.quality.internal.domain.MaterialUnusable
import com.labos.quality.internal.domain.QcMaterial
import com.labos.quality.internal.domain.QcRun
import com.labos.quality.internal.domain.QcTarget
import com.labos.quality.internal.domain.QcViolation
import com.labos.quality.internal.domain.TargetMissing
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
 * QC runs (ADR-083): each run's values are compared with their targets and checked against the
 * Westgard rules the test uses (REQ-QUAL-003); a rejected run raises a violation, which holds the
 * test on the analyzer until it is resolved ([ResolveQcViolations]).
 */
@Service
internal class RecordQcRuns(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val setup: QcSetupRepository,
    private val runs: QcRunRepository,
    private val recorder: QcRunRecorder,
    private val analyzers: Analyzers,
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
        val entered =
            form.values.map { RunValue(materials.getValue(it.materialId), targets.getValue(it.materialId to it.parameterCode), it.value) }
        return recorder.record(subject, form.runAt, entered, actor())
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
                    if (!QcTarget.fits(value.value)) add(FieldError("readings[$index].value", "Digits"))
                }
            }
        if (errors.isNotEmpty()) throw InvalidRun(errors)
    }

    private fun actor() = checkNotNull(ActorContext.current().userId) { "Staff record QC" }

    companion object {
        const val RUN = "quality.qc-run"

        /** How far ahead of the server's clock a run's time may be, for a PC's clock a little fast. */
        val CLOCK_SKEW: Duration = Duration.ofMinutes(5)

        /** How long ago a run may have been, for runs entered after a downtime. */
        val OLDEST_RUN: Duration = Duration.ofDays(31)
    }
}
