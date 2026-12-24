package com.labos.results.internal.web

import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.app.AlertList
import com.labos.results.internal.app.AlertRecord
import com.labos.results.internal.app.CriticalCalls
import com.labos.results.internal.domain.CallForm
import com.labos.results.internal.domain.ContactForm
import com.labos.results.internal.domain.CriticalAlertId
import com.labos.results.internal.domain.CriticalCall
import com.labos.results.internal.domain.EscalationContact
import com.labos.results.internal.web.api.CriticalAlertsApi
import com.labos.results.internal.web.api.model.AlertDoctor
import com.labos.results.internal.web.api.model.AlertEscalation
import com.labos.results.internal.web.api.model.AlertStatus
import com.labos.results.internal.web.api.model.CallBack
import com.labos.results.internal.web.api.model.CallRelation
import com.labos.results.internal.web.api.model.CriticalAlertList
import com.labos.results.internal.web.api.model.CriticalPolicy
import com.labos.results.internal.web.api.model.CriticalValue
import com.labos.results.internal.web.api.model.Flag
import com.labos.results.internal.web.api.model.NewCriticalCall
import org.springframework.core.convert.converter.Converter
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.results.internal.domain.CriticalPolicy as CriticalPolicyRule
import com.labos.results.internal.web.api.model.AlertList as AlertListView
import com.labos.results.internal.web.api.model.CriticalAlert as CriticalAlertView
import com.labos.results.internal.web.api.model.CriticalCall as CriticalCallView
import com.labos.results.internal.web.api.model.EscalationContact as EscalationContactView
import com.labos.results.internal.web.api.model.EscalationStep as EscalationStepView

/** The critical-calls board, the call log and the lab's call time (contract: results.yaml, ADR-068). */
@RestController
internal class CriticalAlertController(
    private val criticalCalls: CriticalCalls,
    private val idempotency: Idempotency,
) : CriticalAlertsApi {
    @Requires(ResultsPermissions.VIEW, Purpose.CARE)
    override fun listCriticalAlerts(status: AlertListView?): ResponseEntity<CriticalAlertList> {
        val list = if (status == AlertListView.CLOSED) AlertList.CLOSED else AlertList.OPEN
        return ResponseEntity.ok(CriticalAlertList(criticalCalls.board(list).map { it.toView() }))
    }

    @Requires(ResultsPermissions.LOG_CRITICAL_CALL, Purpose.CARE)
    override fun logCriticalCall(
        idempotencyKey: UUID,
        alertId: UUID,
        newCriticalCall: NewCriticalCall,
    ): ResponseEntity<CriticalAlertView> =
        idempotency
            .execute(idempotencyKey, LOG_CALL, mapOf("alertId" to alertId, "call" to newCriticalCall)) {
                val form =
                    CallForm(
                        person = newCriticalCall.person,
                        relation = newCriticalCall.relation.value,
                        phone = newCriticalCall.phone,
                        reached = newCriticalCall.reached,
                        readBack = newCriticalCall.readBack,
                        note = newCriticalCall.note,
                    )
                IdempotentResponse.created(criticalCalls.log(CriticalAlertId(alertId), form).toView())
            }.toResponseEntity()

    @Requires(ResultsPermissions.VIEW, Purpose.CARE)
    override fun getCriticalPolicy(): ResponseEntity<CriticalPolicy> =
        ResponseEntity.ok(
            criticalCalls.policy().toView(),
        )

    @Requires(ResultsPermissions.MANAGE_CRITICAL_POLICY, Purpose.CARE)
    override fun setCriticalPolicy(criticalPolicy: CriticalPolicy): ResponseEntity<CriticalPolicy> =
        ResponseEntity.ok(
            criticalCalls
                .setPolicy(
                    criticalPolicy.callWithinMinutes,
                    criticalPolicy.escalation?.toForm(),
                    criticalPolicy.secondEscalation?.toForm(),
                )
                .toView(),
        )

    private fun CriticalPolicyRule.toView(): CriticalPolicy =
        CriticalPolicy(callWithinMinutes, escalation?.toView(), secondEscalation?.toView())

    private fun EscalationContactView.toForm() = ContactForm(name, mobile)

    private fun EscalationContact.toView() = EscalationContactView(name, mobile)

    private companion object {
        const val LOG_CALL = "results.critical-calls.create"
    }
}

private fun AlertRecord.toView(): CriticalAlertView =
    CriticalAlertView(
        id = alert.id.value,
        status = AlertStatus.forValue(status.name.lowercase()),
        openedAt = alert.openedAt.atUtc(),
        dueAt = alert.dueAt.atUtc(),
        closedAt = alert.closedAt?.atUtc(),
        test = test.toSummary(),
        criticalValues = if (valuesShown) criticalValues() else emptyList(),
        calls = alert.calls.map { it.toView() },
        escalations =
            alert.escalations.map {
                AlertEscalation(EscalationStepView.forValue(it.contact.code), it.sentAt.atUtc(), it.failedAt?.atUtc())
            },
        doctor = doctor?.let { AlertDoctor(it.fullName, it.mobile) },
        callBack = corrected?.let { earlier -> CallBack(earlier.id.value, earlier.calls.map { it.toView() }) },
    )

/** The test's current values beyond a critical limit. */
private fun AlertRecord.criticalValues(): List<CriticalValue> {
    val definitions = test.version.parameters.associateBy { it.code }
    return test.test.parameters.mapNotNull { parameter ->
        val current = parameter.current?.takeIf { it.evaluation.flag?.critical == true } ?: return@mapNotNull null
        val definition = definitions[parameter.code]
        CriticalValue(
            parameterCode = parameter.code,
            parameterName = definition?.name ?: parameter.code,
            reportedValue = current.evaluation.reported,
            flag = Flag.forValue(checkNotNull(current.evaluation.flag).code),
            unit = current.evaluation.unit,
            range = current.evaluation.range?.toView(definition?.decimals),
            printed = current.evaluation.printed(definition),
        )
    }
}

private fun CriticalCall.toView(): CriticalCallView =
    CriticalCallView(
        id = id,
        calledAt = calledAt.atUtc(),
        calledBy = calledBy.value,
        person = person,
        relation = CallRelation.forValue(relation.code),
        phone = phone,
        reached = reached,
        readBack = readBack,
        note = note,
    )

/** Reads the board's list from the query string by its contract value, such as `closed`. */
@Component
internal class AlertListConverter : Converter<String, AlertListView> {
    override fun convert(source: String): AlertListView = AlertListView.forValue(source)
}
