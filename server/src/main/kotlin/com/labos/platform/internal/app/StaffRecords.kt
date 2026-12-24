package com.labos.platform.internal.app

import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Purpose
import com.labos.platform.StaffProfile
import com.labos.platform.StaleVersion
import com.labos.platform.UserId
import com.labos.platform.internal.db.ActiveGrant
import com.labos.platform.internal.db.AppUserRepository
import com.labos.platform.internal.db.NcahpRegistrationRepository
import com.labos.platform.internal.db.RoleGrantRepository
import com.labos.platform.internal.db.StaffProfileRepository
import com.labos.platform.internal.db.UserStatus
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Writes the lab's staff accounts and role grants, each change with its audit event, under the
 * statutory purpose of the lab's access control (guide §6.6, §8.4). Callers check the permission
 * and [StaffRules] first, inside the same transaction.
 */
@Component
internal class StaffRecords(
    private val users: AppUserRepository,
    private val grants: RoleGrantRepository,
    private val profiles: StaffProfileRepository,
    private val registrations: NcahpRegistrationRepository,
    private val auditLog: AuditLog,
) {
    fun createAccount(
        id: UserId,
        subject: String,
        displayName: String,
        email: String,
        at: OffsetDateTime,
        by: UUID?,
    ) {
        users.insert(id, subject, displayName, email, at, by)
        auditLog.record(AuditEntry("platform.user.created", ACCOUNT, id.value, Purpose.STATUTORY))
    }

    fun grant(
        userId: UserId,
        grant: ActiveGrant,
        at: OffsetDateTime,
        by: UUID?,
    ) {
        val id = grants.grant(userId, grant.role, grant.siteId, at, by)
        auditLog.record(AuditEntry("platform.role.granted", GRANT, id, Purpose.STATUTORY, detail(userId, grant)))
    }

    fun revoke(
        userId: UserId,
        grantId: UUID,
        grant: ActiveGrant,
        at: OffsetDateTime,
        by: UUID?,
    ) {
        grants.revoke(grantId, at, by)
        auditLog.record(AuditEntry("platform.role.revoked", GRANT, grantId, Purpose.STATUTORY, detail(userId, grant)))
    }

    /** Records [profile] in the staff registry (ADR-047), in place of any the staff member had. */
    fun saveProfile(
        profile: StaffProfile,
        at: OffsetDateTime,
        by: UUID?,
    ) {
        profiles.save(profile, at, by)
        // Codes and dates only: the names and numbers themselves stay in the registry.
        val registration = profile.councilRegistration
        val detail =
            mapOf(
                "qualifications" to profile.qualifications.joinToString(",") { "${it.degree.code}:${it.subject.code}" },
                "councilRegistration" to (registration != null),
                "councilValidUntil" to registration?.validUntil?.toString(),
            )
        auditLog.record(AuditEntry("platform.user.profile-changed", ACCOUNT, profile.userId.value, Purpose.STATUTORY, detail))
    }

    /** Records [registration] as [user]'s with the allied and healthcare council (ADR-117), in place of any they had. */
    fun saveNcahpRegistration(
        user: UserId,
        registration: NcahpRegistration,
        at: OffsetDateTime,
        by: UUID?,
    ) {
        registrations.save(user, registration, at, by)
        val detail = mapOf("validUntil" to registration.validUntil.toString())
        auditLog.record(AuditEntry("platform.user.ncahp-registration-changed", ACCOUNT, user.value, Purpose.STATUTORY, detail))
    }

    /** Names the account at [expectedVersion] [displayName], and moves it to its next version. */
    fun rename(
        id: UserId,
        expectedVersion: Int,
        displayName: String,
        at: OffsetDateTime,
        by: UUID?,
    ) {
        if (!users.rename(id, expectedVersion, displayName, at, by)) throw StaleVersion()
        auditLog.record(AuditEntry("platform.user.renamed", ACCOUNT, id.value, Purpose.STATUTORY))
    }

    /** Moves the account at [expectedVersion] to its next version, in [status] when it is given. */
    fun update(
        id: UserId,
        expectedVersion: Int,
        status: UserStatus?,
        at: OffsetDateTime,
        by: UUID?,
    ) {
        if (!users.update(id, expectedVersion, status, at, by)) throw StaleVersion()
        val action =
            when (status) {
                UserStatus.ACTIVE -> "platform.user.reactivated"
                UserStatus.DEACTIVATED -> "platform.user.deactivated"
                null -> return
            }
        auditLog.record(AuditEntry(action, ACCOUNT, id.value, Purpose.STATUTORY))
    }

    private fun detail(
        userId: UserId,
        grant: ActiveGrant,
    ): Map<String, Any?> = mapOf("userId" to userId.value, "role" to grant.role.code, "siteId" to grant.siteId?.value)

    private companion object {
        const val ACCOUNT = "platform.app-user"
        const val GRANT = "platform.role-grant"
    }
}
