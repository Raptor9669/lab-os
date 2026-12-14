package com.labos.platform.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.db.ActiveGrant
import com.labos.platform.internal.db.AppUserRepository
import com.labos.platform.internal.db.TenantRepository
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.util.UUID

/** Someone to add to the lab's staff, by their work email, and the roles they are to hold. */
internal data class StaffAddition(
    val displayName: String,
    /** Lower case, as Keycloak keeps it. */
    val email: String,
    val roles: Set<ActiveGrant>,
)

/** What adding a staff member returns, and what a retry with the same key gets again. */
internal data class StaffMemberAdded(
    val userId: UUID,
)

/**
 * Adds a staff member to the current lab (implementation guide §8.1, §22.3), once for each
 * idempotency key.
 *
 * The roles, the plan's limit and whether they are already on staff are checked first, so nobody
 * is invited to a lab that can't take them. Keycloak is readied next, outside any transaction: the
 * person, invited to set a password if they have none, and their membership of the lab's
 * organization. One transaction then gives them their account and roles, checking again.
 */
@Service
internal class AddStaffMember(
    private val tenants: TenantRepository,
    private val users: AppUserRepository,
    private val directory: StaffDirectory,
    private val rules: StaffRules,
    private val records: StaffRecords,
    private val idempotency: Idempotency,
    private val policy: Policy,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    fun add(
        idempotencyKey: UUID,
        addition: StaffAddition,
    ): IdempotentResponse<StaffMemberAdded> {
        policy.require(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
        val onStaff =
            checkNotNull(
                readOnly.execute {
                    rules.checkRoles(addition.roles)
                    (users.findByEmail(addition.email) != null).also { onStaff -> if (!onStaff) rules.requireRoomForOneMore() }
                },
            )
        // Someone already on staff is never invited again: either this key added them, or it is refused.
        val subject = if (onStaff) null else invite(addition)
        return idempotency.execute(idempotencyKey, ADD_OPERATION, addition) {
            users.lockStaff()
            val person = subject?.takeIf { users.findBySubject(it) == null } ?: throw StaffMemberExists()
            rules.checkRoles(addition.roles)
            rules.requireRoomForOneMore()
            val id = UserId.new()
            val now = clock.nowMicros().atUtc()
            val by = ActorContext.current().userId?.value
            records.createAccount(id, person, addition.displayName, addition.email, now, by)
            addition.roles.forEach { records.grant(id, it, now, by) }
            IdempotentResponse.created(StaffMemberAdded(id.value))
        }
    }

    /** The person's subject in Keycloak, now a member of the lab's organization. */
    private fun invite(addition: StaffAddition): String {
        val tenant = checkNotNull(readOnly.execute { tenants.findById(TenantContext.current()) })
        val subject = directory.ensurePerson(addition.email, addition.displayName)
        directory.addMember(tenant.slug, subject)
        return subject
    }

    private companion object {
        const val ADD_OPERATION = "platform.staff.add"
    }
}
