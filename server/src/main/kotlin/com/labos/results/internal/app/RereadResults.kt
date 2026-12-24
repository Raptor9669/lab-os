package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.results.events.PatientResultsMoved
import com.labos.results.events.ResultRecorded
import com.labos.results.internal.db.PatientReadingRepository
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.ParameterResult
import com.labos.results.internal.domain.PatientBasis
import com.labos.results.internal.domain.RecordedValue
import com.labos.results.internal.domain.Revision
import com.labos.results.internal.domain.TestResult
import com.labos.results.internal.domain.TestResultStatus
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Reads a visit's values again when its patient's sex or birth date (REQ-RSLT-021, ADR-103) or what
 * it says of a pregnancy (REQ-RSLT-026, ADR-110) is corrected: reference ranges, flags and critical
 * limits go by them. A test not yet validated
 * is read again at once, each value that reads differently as a new revision, and a value calculated from
 * the patient's age or sex is worked out again (ADR-149). A validated test is
 * never changed: it says its values were read against the earlier details, reporting won't sign it
 * so, and it is read again when someone reopens it. Values are read again in the same way when a
 * signatory approves a corrected reference range for them (REQ-RSLT-035, ADR-145).
 */
@Service
internal class RereadResults(
    private val results: TestResultRepository,
    private val readings: PatientReadingRepository,
    private val visits: Visits,
    private val readingVersions: ReadingVersions,
    private val deltaChecks: DeltaChecks,
    private val calculations: Calculations,
    private val criticalAlerts: CriticalAlertTracker,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** [visitId]'s copy of its patient's sex or birth date, or its pregnancy, was corrected. Hearing of it twice changes nothing more. */
    @Transactional
    fun corrected(visitId: VisitId) {
        val visit = visits.find(visitId) ?: return
        val onVisit = results.findByVisit(visitId).filterNot { it.status.dropped }.map { it.id }
        results.lockAndFindAll(onVisit).values.sortedBy { it.id.value }.filter { stale(it, visit) }.forEach { test ->
            if (test.status == TestResultStatus.VALIDATED) {
                if (readings.markCorrected(test.id)) audit("results.test-result.patient-corrected", test)
            } else {
                reread(test, visit, PATIENT_CORRECTED)
            }
        }
    }

    /** Reads open [test] again, whose ranges a signatory just corrected. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun rangesCorrected(test: TestResult) = reread(test, visitOf(test), RANGES_CORRECTED)

    /**
     * [visitId] moved [from] one patient [to] another (REQ-RSLT-031, ADR-141): its tests are theirs, and
     * each value is read against them, with their earlier results. A validated test waits to be sent
     * back and validated again, whatever its values say: who it is about has changed.
     */
    @Transactional
    fun moved(
        visitId: VisitId,
        from: PatientId,
        to: PatientId,
    ) {
        val visit = visits.find(visitId)?.takeIf { it.patientId == to } ?: return
        val onVisit = results.lockAndFindAll(results.findByVisit(visitId).map { it.id }).values
        onVisit.filter { it.patientId != to }.sortedBy { it.id.value }.forEach { test ->
            readings.belongTo(test.id, to)
            when {
                test.status.dropped -> Unit
                test.status != TestResultStatus.VALIDATED -> reread(test.copy(patientId = to), visit, PATIENT_CORRECTED)
                readings.markCorrected(test.id) -> audit("results.test-result.patient-corrected", test)
            }
        }
        events.publishEvent(PatientResultsMoved(Ids.new(), TenantContext.current(), clock.nowMicros(), visitId, from, to))
    }

    /** Reads [test] again, just reopened, if its values were read against details or ranges since corrected. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun reopened(test: TestResult) {
        when {
            test.patientCorrected -> reread(test, visitOf(test), PATIENT_CORRECTED)
            test.rangesCorrected -> reread(test, visitOf(test), RANGES_CORRECTED)
        }
    }

    private fun visitOf(test: TestResult): VisitSummary =
        checkNotNull(visits.find(test.visitId)) { "A test result's visit is the lab's" }

    private fun stale(
        test: TestResult,
        visit: VisitSummary,
    ): Boolean = test.patient != PatientBasis.of(visit, test.collectedAt)

    /** Makes [test] go by who [visit] says the patient was, and records each value that now reads differently as a new revision. */
    private fun reread(
        test: TestResult,
        visit: VisitSummary,
        reason: String,
    ) {
        val read = test.copy(patient = PatientBasis.of(visit, test.collectedAt))
        readings.readAgainst(test.id, read.patient)
        audit("results.test-result.reread", test)
        val version = readingVersions.of(test)
        val recalculated = calculations.forPatient(read, version, reason, clock.nowMicros())
        val reread =
            recalculated +
                test.parameters.filter { parameter -> recalculated.none { it.parameter.id == parameter.id } }.mapNotNull { parameter ->
                    val current = parameter.current ?: return@mapNotNull null
                    rereadOf(read, version, parameter, current, reason)?.let { RecordedValue(parameter, it) }
                }
        reread.forEach { (parameter, revision) ->
            results.addRevision(parameter.id, revision)
            events.publishEvent(
                ResultRecorded(
                    Ids.new(),
                    TenantContext.current(),
                    revision.recordedAt,
                    test.id,
                    test.orderItemId,
                    parameter.code,
                    revision.number,
                ),
            )
        }
        criticalAlerts.recorded(read, reread)
    }

    /** [current] read against [test]'s patient and ranges, as [parameter]'s next revision; null when it reads the same. */
    private fun rereadOf(
        test: TestResult,
        version: TestVersionDetails,
        parameter: ParameterResult,
        current: Revision,
        reason: String,
    ): Revision? {
        // One that couldn't be measured says the same of anyone.
        if (current.notMeasurable != null) return null
        val definition = version.parameters.first { it.code == parameter.code }
        val evaluation = current.readAgainst(definition, test.patient)
        val delta = deltaChecks.check(test, definition, evaluation)
        if (evaluation == current.evaluation && delta == current.delta) return null
        return current.copy(
            number = parameter.revisions.size + 1,
            evaluation = evaluation,
            reason = reason,
            recordedAt = clock.nowMicros(),
            delta = delta,
            reassessed = true,
        )
    }

    private fun audit(
        action: String,
        test: TestResult,
    ) {
        auditLog.record(AuditEntry(action, TestResultIntake.ENTITY, test.id.value, Purpose.CARE))
    }

    companion object {
        /** Why a value has a revision that only reads it again. */
        const val PATIENT_CORRECTED = "The patient, or their sex, birth date or pregnancy, was corrected"
        const val RANGES_CORRECTED = "The test's reference range was corrected"
    }
}
