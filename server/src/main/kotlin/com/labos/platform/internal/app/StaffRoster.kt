package com.labos.platform.internal.app

import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaffProfile
import com.labos.platform.UserId
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.db.ActiveGrant
import com.labos.platform.internal.db.AppUserRepository
import com.labos.platform.internal.db.NcahpRegistrationRepository
import com.labos.platform.internal.db.RoleGrantRepository
import com.labos.platform.internal.db.StaffProfileRepository
import com.labos.platform.internal.db.UserStatus
import com.labos.platform.internal.db.jooq.tables.records.AppUserRecord
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/** A staff member's account in the lab: who they are, whether it is active, and the roles it holds. */
internal data class StaffAccount(
    val id: UserId,
    val displayName: String,
    val email: String?,
    val status: UserStatus,
    /** Kept while the account is deactivated, to hold again once it is reactivated. */
    val roles: Set<ActiveGrant>,
    /** Their profile in the staff registry (ADR-047), or null until the lab admin records one. */
    val profile: StaffProfile?,
    /** Their registration as a technologist (ADR-117), or null until the lab admin records one. */
    val ncahpRegistration: NcahpRegistration?,
    val addedAt: Instant,
    val version: Int,
)

/** The lab's staff accounts, as its lab admin sees them (implementation guide §22.3). */
@Service
internal class StaffRoster(
    private val users: AppUserRepository,
    private val grants: RoleGrantRepository,
    private val profiles: StaffProfileRepository,
    private val registrations: NcahpRegistrationRepository,
    private val policy: Policy,
    transactionManager: PlatformTransactionManager,
) {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    /** Up to [limit] accounts in name order, after the account [after] when it is given. */
    fun page(
        after: UserId?,
        limit: Int,
    ): List<StaffAccount> {
        policy.require(PlatformPermissions.VIEW_STAFF, Purpose.STATUTORY)
        return checkNotNull(readOnly.execute { withRoles(users.page(after, limit) ?: throw InvalidStaffCursor()) })
    }

    fun get(id: UserId): StaffAccount {
        policy.require(PlatformPermissions.VIEW_STAFF, Purpose.STATUTORY)
        return checkNotNull(readOnly.execute { account(id) })
    }

    /** The account as it stands, for a use case that has already checked its permission. */
    fun account(id: UserId): StaffAccount =
        withRoles(listOfNotNull(users.findById(id))).singleOrNull() ?: throw ResourceNotFound(STAFF_MEMBER)

    private fun withRoles(records: List<AppUserRecord>): List<StaffAccount> {
        val ids = records.map { UserId(it.id) }
        val roles = grants.unrevokedGrantsOf(ids)
        val registry = profiles.findAll(ids)
        val ncahp = registrations.findAll(ids)
        return records.map { record ->
            StaffAccount(
                id = UserId(record.id),
                displayName = record.displayName,
                email = record.email,
                status = UserStatus.fromCode(record.status),
                roles = roles[UserId(record.id)]?.values.orEmpty().toSet(),
                profile = registry[UserId(record.id)],
                ncahpRegistration = ncahp[UserId(record.id)],
                addedAt = record.createdAt.toInstant(),
                version = record.version,
            )
        }
    }

    companion object {
        /** What a missing account is called in the problem. */
        const val STAFF_MEMBER = "platform.staff-member"
    }
}
