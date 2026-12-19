package com.labos.platform.internal.web

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.NoPermissionRequired
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.atUtc
import com.labos.platform.internal.app.StaffIdentity
import com.labos.platform.internal.app.StaffSessions
import com.labos.platform.internal.policy.PolicyService
import com.labos.platform.internal.security.StaffAuthentications
import com.labos.platform.internal.security.SupportPrincipal
import com.labos.platform.internal.web.api.SessionApi
import com.labos.platform.internal.web.api.model.CurrentTenant
import com.labos.platform.internal.web.api.model.StaffSession
import com.labos.platform.internal.web.api.model.SupportSessionInfo
import com.labos.platform.internal.web.api.model.TenantSelection
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import com.labos.platform.internal.web.api.model.TenantMembership as TenantMembershipView

/** The signed-in staff member's session: who they are, their labs, and what they may do. */
@RestController
internal class SessionController(
    private val authentications: StaffAuthentications,
    private val sessions: StaffSessions,
    private val policy: PolicyService,
) : SessionApi {
    @NoPermissionRequired("Every signed-in staff member may see their own session")
    override fun getSession(): ResponseEntity<StaffSession> {
        val support = authentications.support()
        if (support != null) return ResponseEntity.ok(support.toSessionView(policy.permissionsOfCurrentActor()))
        val staff = authentications.current()
        return ResponseEntity.ok(staff.toSessionView(policy.permissionsOfCurrentActor()))
    }

    @NoPermissionRequired("Every signed-in staff member may choose among the labs they work for")
    override fun selectTenant(tenantSelection: TenantSelection): ResponseEntity<StaffSession> {
        val staff = sessions.selectTenant(authentications.current(), TenantId(tenantSelection.tenantId))
        authentications.replace(staff)
        val current = checkNotNull(staff.current)
        val permissions =
            TenantContext.runAs(current.tenantId) {
                ActorContext.runAs(Actor.user(current.userId)) { policy.permissionsOfCurrentActor() }
            }
        return ResponseEntity.ok(staff.toSessionView(permissions))
    }
}

/** A support session as the staff web reads it (ADR-089): the operator, the one lab, and what support may do there. */
internal fun SupportPrincipal.toSessionView(permissions: Set<String>): StaffSession =
    StaffSession(
        displayName = grant.operatorName,
        memberships = listOf(TenantMembershipView(tenantId = tenantId.value, tenantName = tenantName)),
        permissions = permissions,
        current = CurrentTenant(tenantId = tenantId.value, tenantName = tenantName),
        support =
            SupportSessionInfo(
                sessionId = grant.sessionId,
                scope = SupportSessionInfo.Scope.forValue(grant.scope.code),
                endsAt = grant.endsAt.atUtc(),
            ),
    )

/** The session as the staff web reads it: who, their labs, and what they may do in the current one. */
internal fun StaffIdentity.toSessionView(permissions: Set<String>): StaffSession =
    StaffSession(
        displayName = displayName,
        memberships = memberships.map { TenantMembershipView(tenantId = it.tenantId.value, tenantName = it.tenantName) },
        permissions = permissions,
        current =
            current?.let {
                CurrentTenant(tenantId = it.tenantId.value, tenantName = it.tenantName, userId = it.userId.value)
            },
    )
