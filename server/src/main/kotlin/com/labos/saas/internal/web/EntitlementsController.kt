package com.labos.saas.internal.web

import com.labos.platform.Entitlements
import com.labos.platform.NoPermissionRequired
import com.labos.platform.TenantContext
import com.labos.platform.TenantNotSelected
import com.labos.saas.internal.web.api.EntitlementsApi
import com.labos.saas.internal.web.api.model.PlanEntitlements
import com.labos.saas.internal.web.api.model.PlanLimit
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController

/** What the current lab's plan includes and limits, for the staff web (guide §9.4). */
@RestController
internal class EntitlementsController(
    private val entitlements: Entitlements,
) : EntitlementsApi {
    @NoPermissionRequired("Every staff member's screens follow what their lab's plan includes")
    override fun getEntitlements(): ResponseEntity<PlanEntitlements> {
        if (TenantContext.currentOrNull() == null) throw TenantNotSelected()
        val current = entitlements.current()
        return ResponseEntity.ok(
            PlanEntitlements(
                features = current.features.sorted(),
                limits = current.limits.toSortedMap().map { (key, value) -> PlanLimit(key = key, value = value) },
                readOnlyFeatures = current.readOnly.sorted(),
            ),
        )
    }
}
