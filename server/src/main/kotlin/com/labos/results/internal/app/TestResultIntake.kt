package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.catalog.Tests
import com.labos.instruments.InstrumentResult
import com.labos.instruments.InstrumentResults
import com.labos.instruments.events.InstrumentResultReceived
import com.labos.orders.OrderItems
import com.labos.orders.Visits
import com.labos.orders.events.OrderItemsCancelled
import com.labos.orders.events.VisitMoved
import com.labos.orders.events.VisitPatientCorrected
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.TenantEventListener
import com.labos.platform.nowMicros
import com.labos.results.TestResultId
import com.labos.results.events.ResultRecorded
import com.labos.results.internal.db.DroppedTestResultRepository
import com.labos.results.internal.db.NewTestResult
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.AnalyzerSource
import com.labos.results.internal.domain.LateValue
import com.labos.results.internal.domain.ParameterResult
import com.labos.results.internal.domain.PatientBasis
import com.labos.results.internal.domain.RecordedValue
import com.labos.results.internal.domain.ResultRules
import com.labos.results.internal.domain.Revision
import com.labos.results.internal.domain.RevisionKind
import com.labos.results.internal.domain.TestResult
import com.labos.results.internal.domain.TestResultStatus
import com.labos.results.internal.domain.ValueSource
import com.labos.specimen.SpecimenId
import com.labos.specimen.Specimens
import com.labos.specimen.events.SpecimenAccepted
import com.labos.specimen.events.SpecimenAliquoted
import com.labos.specimen.events.SpecimenTestAdded
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Makes an accepted sample's test results (REQ-RSLT-001) and records each value a live analyzer sends
 * for them (REQ-RSLT-002, REQ-RSLT-003, REQ-RSLT-004), as the system. A value may be announced before
 * its sample's acceptance is handled, so both make the sample's test results, once.
 */
@Service
internal class TestResultIntake(
    private val specimens: Specimens,
    private val visits: Visits,
    private val tests: Tests,
    private val readingVersions: ReadingVersions,
    private val instrumentResults: InstrumentResults,
    private val results: TestResultRepository,
    private val dropped: DroppedTestResultRepository,
    private val criticalAlerts: CriticalAlertTracker,
    private val deltaChecks: DeltaChecks,
    private val calculations: Calculations,
    private val orderItems: OrderItems,
    private val reflexes: ReflexProposals,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun accepted(specimen: SpecimenId) {
        make(specimen)
    }

    /**
     * Moves the tests poured into an aliquot to its sample (ADR-065). Each sample's tests are made
     * as the sample now is, so this works whichever of the events comes first.
     */
    @Transactional
    fun aliquoted(event: SpecimenAliquoted) {
        make(event.aliquotOf)
        results.moveToSpecimen(event.items.map { it.orderItemId }, event.specimenId, event.sampleId, event.occurredAt)
        make(event.specimenId, always = true)
    }

    /**
     * Cancels the results of the tests cancelled at their visit (ADR-100), as the system: they leave
     * the worklists and never change again. A test whose sample isn't accepted yet has no result,
     * and gets none.
     */
    @Transactional
    fun cancelled(event: OrderItemsCancelled) {
        val cancelled = dropped.cancel(event.items)
        cancelled.forEach { test ->
            auditLog.record(AuditEntry("results.test-result.cancelled", ENTITY, test.value, Purpose.CARE))
        }
        reflexes.withdraw(cancelled)
    }

    /** Makes the test result of the test an accepted sample took after it was accepted (ADR-112). */
    @Transactional
    fun testAdded(specimen: SpecimenId) {
        make(specimen, always = true)
    }

    @Transactional
    fun received(event: InstrumentResultReceived) {
        make(event.specimenId)
        val received =
            instrumentResults.find(event.resultId) ?: return log.warn("Instrument result {} isn't one instruments has", event.resultId)
        val test =
            results.lockAndFindByOrderItem(received.orderItemId)
                ?: return log.warn("Instrument result {} is for an order item with no test result", received.id)
        val parameter = test.parameters.firstOrNull { it.code == received.parameterCode }
        val version = readingVersions.of(test)
        val value = received.value.trim()
        when {
            // The value is of the rejected tube, not of the sample the test now waits on (ADR-102).
            dropped.wasSetAside(event.specimenId, received.orderItemId) -> {
                log.info("Instrument result {} is for a sample rejected after acceptance", received.id)
            }

            test.status == TestResultStatus.CANCELLED -> {
                log.info("Instrument result {} is for a test cancelled at its visit", received.id)
            }

            results.hasRevision(received.id) -> {
                log.debug("Instrument result {} is recorded already", received.id)
            }

            parameter == null -> {
                log.warn("Instrument result {} is for a parameter its test doesn't measure", received.id)
            }

            version.parameters.any { it.code == parameter.code && it.calculation != null } -> {
                log.warn("Instrument result {} is for a parameter its test calculates", received.id)
            }

            value.isEmpty() || value.length > ResultRules.MAX_VALUE -> {
                log.warn("Instrument result {} has no value to record", received.id)
            }

            test.status == TestResultStatus.VALIDATED -> {
                keepLate(test, parameter, received, value)
            }

            else -> {
                record(test, version, parameter, received, value)
            }
        }
    }

    /**
     * Keeps [value] of [received] beside [parameter] of [test], which is validated (REQ-RSLT-019): a
     * validated value is never changed, so a person decides what the late one means.
     */
    private fun keepLate(
        test: TestResult,
        parameter: ParameterResult,
        received: InstrumentResult,
        value: String,
    ) {
        val late = LateValue(received.id, value, received.analyzerId, received.units, received.flags, received.receivedAt)
        if (!results.keepLate(parameter.id, late)) return
        log.warn("Instrument result {} came after its test was validated, and is kept beside it", received.id)
        auditLog.record(
            AuditEntry(
                "results.result.late-value-kept",
                ENTITY,
                test.id.value,
                Purpose.CARE,
                detail = mapOf("result" to parameter.id, "instrumentResult" to received.id.value),
            ),
        )
    }

    /** Records [value] of [received] as the next revision of [parameter], and moves [test] on. */
    private fun record(
        test: TestResult,
        version: TestVersionDetails,
        parameter: ParameterResult,
        received: InstrumentResult,
        value: String,
    ) {
        val definition = version.parameters.first { it.code == parameter.code }
        val source =
            AnalyzerSource(received.id, received.analyzerId, received.units, received.flags, received.status, received.assumedUnit)
        val evaluation = ResultRules.evaluate(value, definition, test.patient, source.unit)
        val revision =
            Revision(
                number = parameter.revisions.size + 1,
                value = value,
                evaluation = evaluation,
                source = ValueSource.ANALYZER,
                analyzer = source,
                reason = parameter.reasonFor(REPEATED),
                recordedAt = clock.nowMicros(),
                recordedBy = null,
                // The analyzer ran the sample again (ADR-069).
                kind = if (parameter.current == null) RevisionKind.ENTRY else RevisionKind.RERUN,
                delta = deltaChecks.check(test, definition, evaluation),
            )
        results.addRevision(parameter.id, revision)
        auditLog.record(
            AuditEntry(
                "results.result.recorded",
                ENTITY,
                test.id.value,
                Purpose.CARE,
                detail = mapOf("result" to parameter.id, "revision" to revision.number, "source" to revision.source),
            ),
        )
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
        val recorded = listOf(RecordedValue(parameter, revision)) + calculations.recalculate(test, version, parameter, revision)
        criticalAlerts.recorded(test, recorded)
        val given = recorded.map { it.parameter.id }.toSet()
        val values = test.parameters.count { it.current != null || it.id in given }
        val status = test.statusWith(values)
        results.updateStatus(test.id, status, test.version)
        if (status == TestResultStatus.TO_VALIDATE) orderItems.resulted(listOf(test.orderItemId))
    }

    /** Makes [specimenId]'s test results that aren't made yet: [always], or unless it has some, which is usual. */
    private fun make(
        specimenId: SpecimenId,
        always: Boolean = false,
    ) {
        if (!always && results.hasSpecimen(specimenId)) return
        val specimen = specimens.find(specimenId) ?: return
        // Nothing is tested on a rejected sample, even one accepted first (ADR-102).
        if (specimen.rejectedAt != null) return
        val acceptedAt = specimen.acceptedAt ?: return
        val collectedAt = checkNotNull(specimen.collectedAt) { "An accepted sample was collected" }
        val receivedAt = checkNotNull(specimen.receivedAt) { "An accepted sample was received" }
        val visit = checkNotNull(visits.find(specimen.visitId)) { "A sample's visit is the lab's" }
        val items = visit.items.filter { it.id in specimen.items }
        val versions = tests.versions(items.map { it.testVersionId }.toSet())
        val patient = PatientBasis.of(visit, collectedAt)
        val now = clock.nowMicros()
        items.forEach { item ->
            val version = checkNotNull(versions[item.testVersionId]) { "An ordered test's version is the lab's" }
            results.insertNew(
                NewTestResult(
                    id = TestResultId(Ids.new()),
                    orderItemId = item.id,
                    specimenId = specimen.id,
                    visitId = visit.id,
                    siteId = specimen.siteId,
                    sampleId = specimen.sampleId,
                    testVersionId = item.testVersionId,
                    patient = patient,
                    collectedAt = collectedAt,
                    receivedAt = receivedAt,
                    acceptedAt = acceptedAt,
                    parameters = version.parameters.map { it.code },
                    patientId = visit.patientId,
                    testId = version.testId,
                    urgent = visit.urgent,
                    sampleRemarks = specimen.remarks,
                ),
                now,
            )
        }
    }

    companion object {
        const val ENTITY = "results.test-result"

        /** Why an analyzer's value replaces the one before it. */
        const val REPEATED = "The analyzer sent another value"
        private val log = LoggerFactory.getLogger(TestResultIntake::class.java)
    }
}

/** Hears of accepted samples and aliquots from specimen, and of results from instruments. */
@Component
internal class ResultsListener(
    private val intake: TestResultIntake,
    private val reread: RereadResults,
) {
    @TenantEventListener
    fun on(event: SpecimenAccepted) = intake.accepted(event.specimenId)

    @TenantEventListener
    fun on(event: SpecimenAliquoted) = intake.aliquoted(event)

    @TenantEventListener
    fun on(event: SpecimenTestAdded) = intake.testAdded(event.specimenId)

    @TenantEventListener
    fun on(event: InstrumentResultReceived) = intake.received(event)

    @TenantEventListener
    fun on(event: OrderItemsCancelled) = intake.cancelled(event)

    /** Only a corrected sex, birth date or pregnancy changes how a value reads (ADR-103, ADR-110). */
    @TenantEventListener
    fun on(event: VisitPatientCorrected) {
        if (event.clinical) reread.corrected(event.visitId)
    }

    @TenantEventListener
    fun on(event: VisitMoved) = reread.moved(event.visitId, event.from, event.to)
}
