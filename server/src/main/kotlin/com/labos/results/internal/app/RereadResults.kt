package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.catalog.Tests
import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.results.events.ResultRecorded
import com.labos.results.internal.db.PatientReadingRepository
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.ParameterResult
import com.labos.results.internal.domain.PatientAge
import com.labos.results.internal.domain.ResultRules
import com.labos.results.internal.domain.Revision
import com.labos.results.internal.domain.TestResult
import com.labos.results.internal.domain.TestResultStatus
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Reads a visit's values again when its patient's sex or birth date is corrected (REQ-RSLT-021,
 * ADR-103): reference ranges, flags and critical limits go by sex and age. A test not yet validated
 * is read again at once, each value that reads differently as a new revision. A validated test is
 * never changed: it says its values were read against the earlier details, reporting won't sign it
 * so, and it is read again when someone reopens it.
 */
@Service
internal class RereadResults(
    private val results: TestResultRepository,
    private val readings: PatientReadingRepository,
    private val visits: Visits,
    private val tests: Tests,
    private val deltaChecks: DeltaChecks,
    private val criticalAlerts: CriticalAlertTracker,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** [visitId]'s copy of its patient's sex or birth date was corrected. Hearing of it twice changes nothing more. */
    @Transactional
    fun corrected(visitId: VisitId) {
        val visit = visits.find(visitId) ?: return
        val onVisit = results.findByVisit(visitId).filterNot { it.status.dropped }.map { it.id }
        results.lockAndFindAll(onVisit).values.sortedBy { it.id.value }.filter { stale(it, visit) }.forEach { test ->
            if (test.status == TestResultStatus.VALIDATED) {
                if (readings.markCorrected(test.id)) audit("results.test-result.patient-corrected", test)
            } else {
                reread(test, visit)
            }
        }
    }

    /** Reads [test] again, just reopened, if its values were read against details since corrected. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun reopened(test: TestResult) {
        if (!test.patientCorrected) return
        val visit = checkNotNull(visits.find(test.visitId)) { "A test result's visit is the lab's" }
        reread(test, visit)
    }

    private fun stale(
        test: TestResult,
        visit: VisitSummary,
    ): Boolean = test.patientSex != visit.patientSex || test.ageDays != PatientAge.inDays(visit.patientBirthDate, test.collectedAt)

    /** Makes [test] go by [visit]'s sex and age, and records each value that now reads differently as a new revision. */
    private fun reread(
        test: TestResult,
        visit: VisitSummary,
    ) {
        val read = test.copy(patientSex = visit.patientSex, ageDays = PatientAge.inDays(visit.patientBirthDate, test.collectedAt))
        readings.readAgainst(test.id, read.patientSex, read.ageDays)
        audit("results.test-result.reread", test)
        val version = checkNotNull(tests.versions(listOf(test.testVersionId))[test.testVersionId]) { "A test result's version exists" }
        test.parameters.forEach { parameter ->
            val current = parameter.current ?: return@forEach
            val revision = rereadOf(read, version, parameter, current) ?: return@forEach
            results.addRevision(parameter.id, revision)
            criticalAlerts.recorded(read, parameter, revision)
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
    }

    /** [current] read against [test]'s sex and age, as [parameter]'s next revision; null when it reads the same. */
    private fun rereadOf(
        test: TestResult,
        version: TestVersionDetails,
        parameter: ParameterResult,
        current: Revision,
    ): Revision? {
        val definition = version.parameters.first { it.code == parameter.code }
        val measured = current.dilutionFactor?.let { ResultRules.diluted(current.value, it) } ?: current.value
        val evaluation =
            current.analyzer
                ?.let { ResultRules.evaluate(measured, definition, test.patientSex, test.ageDays, it.units) }
                ?: ResultRules.evaluate(measured, definition, test.patientSex, test.ageDays)
        if (evaluation == current.evaluation) return null
        return current.copy(
            number = parameter.revisions.size + 1,
            evaluation = evaluation,
            reason = PATIENT_CORRECTED,
            recordedAt = clock.nowMicros(),
            delta = deltaChecks.check(test, definition, evaluation),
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
        const val PATIENT_CORRECTED = "The patient's sex or birth date was corrected"
    }
}
