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
 * open one closes as replaced once no current value of the test is critical. When someone was
 * already told of a critical value, the value that leaves the test with none opens an alert for a
 * call back instead, which closes only with a call (ADR-105). Opening one schedules its escalation
 * at its due time (ADR-088).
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
        val othersCritical = test.parameters.any { it.id != parameter.id && it.current?.evaluation?.flag?.critical == true }
        // An open alert stands while a value is critical, and a call back until someone is reached.
        val stands = critical || othersCritical || open?.corrects != null
        when {
            critical && open == null -> open(test, parameter, revision)
            stands -> Unit
            open != null -> replaced(open, revision)
            else -> alerts.latest(test.id)?.takeIf { it.owesCallBack }?.let { open(test, parameter, revision, corrects = it.id) }
        }
    }

    /**
     * Opens an alert on [revision]: for its critical value, or, when it [corrects] an alert someone
     * was reached about, for the call back the lab owes them. Only a critical value is announced.
     */
    private fun open(
        test: TestResult,
        parameter: ParameterResult,
        revision: Revision,
        corrects: CriticalAlertId? = null,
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
                corrects = corrects,
            )
        alerts.insert(alert)
        escalations.schedule(alert)
        val detail = mapOf("testResult" to test.id.value, "result" to parameter.id, "revision" to revision.number)
        if (corrects != null) {
            val action = "results.critical-alert.call-back-opened"
            auditLog.record(AuditEntry(action, ENTITY, alert.id.value, Purpose.CARE, detail = detail + ("corrects" to corrects.value)))
            return
        }
        auditLog.record(AuditEntry("results.critical-alert.opened", ENTITY, alert.id.value, Purpose.CARE, detail = detail))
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
