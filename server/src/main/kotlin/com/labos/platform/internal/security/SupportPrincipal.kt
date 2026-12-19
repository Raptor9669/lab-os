package com.labos.platform.internal.security

import com.labos.platform.SignedInOperator
import com.labos.platform.SupportGrant
import com.labos.platform.TenantId
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.stereotype.Component
import java.io.Serializable
import java.time.Instant

/**
 * One of our team inside a lab by a support session (ADR-089), signed in to the staff web by an
 * entry link. The lab is fixed for the session. The session store serializes it, so changing its
 * fields needs a new [serialVersionUID].
 */
internal data class SupportPrincipal(
    val tenantId: TenantId,
    val tenantName: String,
    val grant: SupportGrant,
    val enteredAt: Instant,
) : Serializable {
    private companion object {
        private const val serialVersionUID = 1L
    }
}

/** The authentication an entry link gives: no credentials kept, and no authorities, which come from the policy layer. */
internal class SupportAuthentication(
    private val principal: SupportPrincipal,
) : AbstractAuthenticationToken(emptyList()) {
    init {
        isAuthenticated = true
    }

    override fun getPrincipal(): SupportPrincipal = principal

    override fun getCredentials(): Any? = null

    override fun getName(): String = principal.grant.operatorId.toString()

    private companion object {
        private const val serialVersionUID = 1L
    }
}

/** The ops console's signed-in operator, for the modules that record who asked (ADR-035). */
@Component
internal class OperatorNames : SignedInOperator {
    override fun displayName(): String = currentOperator().displayName
}
