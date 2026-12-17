package com.labos.platform.internal.security

import com.labos.platform.internal.app.StaffIdentity
import org.springframework.security.authentication.AbstractAuthenticationToken
import java.io.Serializable
import java.util.UUID

/**
 * A staff member who switched back on a shared PC with their PIN (ADR-060), rather than through
 * Keycloak. Their identity is the one their full sign-in on that PC gave them, with the same
 * sign-in time, so the session ends when that one would have.
 */
internal class StaffShiftUser(
    override val staff: StaffIdentity,
    val shiftId: UUID,
    val deviceId: UUID,
) : StaffPrincipal,
    Serializable {
    fun withStaff(staff: StaffIdentity): StaffShiftUser = StaffShiftUser(staff, shiftId, deviceId)

    private companion object {
        private const val serialVersionUID = 1L
    }
}

/** The authentication a PIN gives: no credentials kept, and no authorities, which come from the policy layer. */
internal class ShiftAuthentication(
    private val user: StaffShiftUser,
) : AbstractAuthenticationToken(emptyList()) {
    init {
        isAuthenticated = true
    }

    override fun getPrincipal(): StaffShiftUser = user

    override fun getCredentials(): Any? = null

    override fun getName(): String = user.staff.subject

    private companion object {
        private const val serialVersionUID = 1L
    }
}
