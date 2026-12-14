package com.labos.platform.internal.web

import com.labos.platform.NoPermissionRequired
import com.labos.platform.internal.policy.PolicyService
import com.labos.platform.internal.security.currentOperator
import com.labos.platform.internal.web.api.OperatorSessionApi
import com.labos.platform.internal.web.api.model.OperatorSession
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController

/** The operator signed in to the ops console, and what they may do there (ADR-035). */
@RestController
internal class OperatorSessionController(
    private val policy: PolicyService,
) : OperatorSessionApi {
    @NoPermissionRequired("Every signed-in operator may see their own session")
    override fun getOperatorSession(): ResponseEntity<OperatorSession> =
        ResponseEntity.ok(OperatorSession(displayName = currentOperator().displayName, permissions = policy.permissionsOfCurrentActor()))
}
