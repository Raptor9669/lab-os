package com.labos.saas.internal.web

import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SupportScope
import com.labos.platform.TenantId
import com.labos.platform.atUtc
import com.labos.saas.internal.SaasPermissions
import com.labos.saas.internal.app.LabSupport
import com.labos.saas.internal.app.OperatorSupport
import com.labos.saas.internal.app.SupportRequest
import com.labos.saas.internal.domain.SupportSession
import com.labos.saas.internal.web.api.OpsSupportApi
import com.labos.saas.internal.web.api.SupportApi
import com.labos.saas.internal.web.api.model.SupportEntry
import com.labos.saas.internal.web.api.model.SupportSessionList
import com.labos.saas.internal.web.api.model.SupportSessionRequest
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.time.Clock
import java.util.UUID
import com.labos.saas.internal.web.api.model.SupportScope as SupportScopeView
import com.labos.saas.internal.web.api.model.SupportSession as SupportSessionView

/** Our team's support sessions with a lab, in the ops console (contract: contracts/openapi/saas/saas.yaml, ADR-089). */
@RestController
internal class OpsSupportController(
    private val support: OperatorSupport,
    private val clock: Clock,
) : OpsSupportApi {
    @Requires(SaasPermissions.VIEW_LABS, Purpose.SUPPORT)
    override fun listLabSupportSessions(labId: UUID): ResponseEntity<SupportSessionList> =
        ResponseEntity.ok(SupportSessionList(support.list(TenantId(labId)).map { it.toView(clock) }))

    @Requires(SaasPermissions.REQUEST_SUPPORT, Purpose.SUPPORT)
    override fun requestSupportSession(
        labId: UUID,
        idempotencyKey: UUID,
        supportSessionRequest: SupportSessionRequest,
    ): ResponseEntity<SupportSessionView> {
        val lab = TenantId(labId)
        val request =
            SupportRequest(
                SupportScope.fromCode(supportSessionRequest.scope.value),
                supportSessionRequest.reason,
                supportSessionRequest.minutes,
            )
        val receipt = support.request(lab, idempotencyKey, request)
        val session = support.get(lab, receipt.body.sessionId).toView(clock)
        return IdempotentResponse(receipt.status, session, receipt.replayed).toResponseEntity {
            location(URI.create("/ops/v1/saas/labs/$labId/support-sessions/${it.id}"))
        }
    }

    @Requires(SaasPermissions.REQUEST_SUPPORT, Purpose.SUPPORT)
    override fun withdrawSupportSession(
        labId: UUID,
        sessionId: UUID,
    ): ResponseEntity<SupportSessionView> = ResponseEntity.ok(support.withdraw(TenantId(labId), sessionId).toView(clock))

    @Requires(SaasPermissions.REQUEST_SUPPORT, Purpose.SUPPORT)
    override fun endLabSupportSession(
        labId: UUID,
        sessionId: UUID,
    ): ResponseEntity<SupportSessionView> = ResponseEntity.ok(support.end(TenantId(labId), sessionId).toView(clock))

    @Requires(SaasPermissions.REQUEST_SUPPORT, Purpose.SUPPORT)
    override fun enterLab(
        labId: UUID,
        sessionId: UUID,
    ): ResponseEntity<SupportEntry> {
        val link = support.entryLink(TenantId(labId), sessionId)
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(SupportEntry(link.url, link.expiresAt.atUtc()))
    }
}

/** The lab admin's decisions on our support team's requests (contract: contracts/openapi/saas/saas.yaml, ADR-089). */
@RestController
internal class SupportSessionController(
    private val support: LabSupport,
    private val clock: Clock,
) : SupportApi {
    @Requires(SaasPermissions.APPROVE_SUPPORT, Purpose.SUPPORT)
    override fun listSupportSessions(): ResponseEntity<SupportSessionList> =
        ResponseEntity.ok(SupportSessionList(support.list().map { it.toView(clock) }))

    @Requires(SaasPermissions.APPROVE_SUPPORT, Purpose.SUPPORT)
    override fun approveSupportSession(sessionId: UUID): ResponseEntity<SupportSessionView> =
        ResponseEntity.ok(support.approve(sessionId).toView(clock))

    @Requires(SaasPermissions.APPROVE_SUPPORT, Purpose.SUPPORT)
    override fun refuseSupportSession(sessionId: UUID): ResponseEntity<SupportSessionView> =
        ResponseEntity.ok(support.refuse(sessionId).toView(clock))

    @Requires(SaasPermissions.APPROVE_SUPPORT, Purpose.SUPPORT)
    override fun endSupportSession(sessionId: UUID): ResponseEntity<SupportSessionView> =
        ResponseEntity.ok(support.end(sessionId).toView(clock))
}

private fun SupportSession.toView(clock: Clock): SupportSessionView =
    SupportSessionView(
        id = id,
        operatorName = operatorName,
        scope = SupportScopeView.forValue(scope.code),
        reason = reason,
        minutes = minutes,
        requestedAt = requestedAt.atUtc(),
        state = SupportSessionView.State.forValue(state(clock.instant()).code),
        decidedAt = decidedAt?.atUtc(),
        endsAt = endsAt?.atUtc(),
        endedAt = endedAt?.atUtc(),
        endedBy = endedByType?.let { SupportSessionView.EndedBy.forValue(it.code) },
    )
