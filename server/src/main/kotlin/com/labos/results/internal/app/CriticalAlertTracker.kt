package com.labos.results.internal.app

import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.results.events.CriticalValueDetected
import com.labos.results.internal.db.CriticalAlertRepository
import com.labos.results.internal.domain.AlertClosure
import com.labos.results.internal.domain.CriticalAlert
import com.labos.results.internal.domain.CriticalAlertId
import com.labos.results.internal.domain.ParameterResult
import com.labos.results.internal.domain.Revision
import com.labos.results.internal.domain.TestResult
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component

/**
 * Opens and closes a test's critical alert as its values are recorded (REQ-RSLT-009, ADR-068), in the
 * transaction that records them: a critical value opens one unless the test has one open, and the
 * open one closes as replaced once no current value of the test is critical. Opening one schedules
 * its escalation at its due time (ADR-088).
 */
@Component
internal class CriticalAlertTracker(
    private val alerts: CriticalAlertRepository,
    private val escalations: CriticalAlertEscalations,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
) {
    /** [revision] has just become [parameter]'s value in [test]. */
    fun recorded(
        test: TestResult,
        parameter: ParameterResult,
        revision: Revision,
    ) {
        val open = alerts.lockOpen(test.id)
        val critical = revision.evaluation.flag?.critical == true
        when {
            critical && open == null -> {
                open(test, parameter, revision)
            }

            !critical && open != null &&
                test.parameters.none {
                    it.id != parameter.id && it.current?.evaluation?.flag?.critical == true
                }
            -> {
                replaced(open, revision)
            }
        }
    }

    private fun open(
        test: TestResult,
        parameter: ParameterResult,
        revision: Revision,
    ) {
        val alert =
            CriticalAlert(
                id = CriticalAlertId(Ids.new()),
                testResultId = test.id,
                resultId = parameter.id,
                revision = revision.number,
                openedAt = revision.recordedAt,
                dueAt = alerts.policy().dueFrom(revision.recordedAt),
                closedAt = null,
                closedAs = null,
                calls = emptyList(),
            )
        alerts.insert(alert)
        escalations.schedule(alert)
        auditLog.record(
            AuditEntry(
                "results.critical-alert.opened",
                ENTITY,
                alert.id.value,
                Purpose.CARE,
                detail = mapOf("testResult" to test.id.value, "result" to parameter.id, "revision" to revision.number),
            ),
        )
        events.publishEvent(
            CriticalValueDetected(
                Ids.new(),
                TenantContext.current(),
                alert.openedAt,
                alert.id.value,
                test.id,
                test.orderItemId,
                test.visitId,
                parameter.code,
                alert.dueAt,
            ),
        )
    }

    private fun replaced(
        alert: CriticalAlert,
        revision: Revision,
    ) {
        alerts.close(alert.id, revision.recordedAt, AlertClosure.REPLACED)
        auditLog.record(
            AuditEntry(
                "results.critical-alert.replaced",
                ENTITY,
                alert.id.value,
                Purpose.CARE,
                detail = mapOf("testResult" to alert.testResultId.value, "revision" to revision.number),
            ),
        )
    }

    companion object {
        const val ENTITY = "results.critical-alert"
    }
}
