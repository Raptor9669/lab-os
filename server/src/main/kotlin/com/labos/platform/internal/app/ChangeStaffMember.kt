package com.labos.platform.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.UserDeactivated
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.db.ActiveGrant
import com.labos.platform.internal.db.AppUserRepository
import com.labos.platform.internal.db.RoleGrantRepository
import com.labos.platform.internal.db.UserStatus
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * Changes a staff member's access to the current lab (implementation guide §8.4, §22.3): the roles
 * they hold, and whether their account is active. Each change is made against the version the lab
 * admin loaded, holds the lab's staff still while it checks the rules, and is audited.
 */
@Service
internal class ChangeStaffMember(
    private val users: AppUserRepository,
    private val grants: RoleGrantRepository,
    private val roster: StaffRoster,
    private val rules: StaffRules,
    private val records: StaffRecords,
    private val policy: Policy,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    /** Gives the account exactly [roles]: those it holds and isn't given are revoked, never deleted. */
    fun changeRoles(
        id: UserId,
        expectedVersion: Int,
        roles: Set<ActiveGrant>,
    ): StaffAccount {
        policy.require(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
        return change(id, expectedVersion) {
            val held = grants.unrevokedGrantsOf(listOf(id))[id].orEmpty()
            val adding = roles - held.values.toSet()
            val revoking = held.filterValues { it !in roles }
            rules.checkRoles(roles, adding)
            if (adding.isEmpty() && revoking.isEmpty()) return@change
            val now = clock.nowMicros().atUtc()
            val by = ActorContext.current().userId?.value
            revoking.forEach { (grantId, grant) -> records.revoke(id, grantId, grant, now, by) }
            adding.forEach { records.grant(id, it, now, by) }
            records.update(id, expectedVersion, status = null, now, by)
            rules.requireLabAdmin()
        }
    }

    /**
     * Deactivates the account, or reactivates it with the roles it kept. A deactivated account holds
     * no permission from its next request on, and can't sign in to the lab.
     */
    fun changeStatus(
        id: UserId,
        expectedVersion: Int,
        status: UserStatus,
    ): StaffAccount {
        policy.require(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
        return change(id, expectedVersion) { account ->
            if (account.status == status) return@change
            val now = clock.nowMicros()
            val by = ActorContext.current().userId
            when (status) {
                UserStatus.DEACTIVATED -> {
                    if (id == by) throw SelfDeactivation()
                    records.update(id, expectedVersion, status, now.atUtc(), by?.value)
                    rules.requireLabAdmin()
                    events.publishEvent(UserDeactivated(Ids.new(), TenantContext.current(), now, id))
                }

                UserStatus.ACTIVE -> {
                    rules.requireRoomForOneMore()
                    records.update(id, expectedVersion, status, now.atUtc(), by?.value)
                }
            }
        }
    }

    /**
     * Corrects the name the lab knows the staff member by (ADR-151). What they did already keeps the name it
     * was recorded with, and their email never changes, since it is how they sign in to every lab they work for.
     */
    fun rename(
        id: UserId,
        expectedVersion: Int,
        displayName: String,
    ): StaffAccount {
        policy.require(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
        return change(id, expectedVersion) { account ->
            if (account.displayName == displayName) return@change
            records.rename(id, expectedVersion, displayName, clock.nowMicros().atUtc(), ActorContext.current().userId?.value)
        }
    }

    /**
     * Records [form] as the staff member's profile in the registry (ADR-047), in place of any they
     * had. The signatory engine reads it, so a change takes effect on the reports they open next.
     */
    fun changeProfile(
        id: UserId,
        expectedVersion: Int,
        form: StaffProfileForm,
    ): StaffAccount {
        policy.require(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
        val profile = StaffProfileRules.check(id, form)
        return change(id, expectedVersion) { account ->
            if (account.profile == profile) return@change
            val now = clock.nowMicros().atUtc()
            val by = ActorContext.current().userId?.value
            records.saveProfile(profile, now, by)
            records.update(id, expectedVersion, status = null, now, by)
        }
    }

    /** Records [registration] as the staff member's with the allied and healthcare council (ADR-117), in place of any they had. */
    fun changeNcahpRegistration(
        id: UserId,
        expectedVersion: Int,
        registration: NcahpRegistration,
    ): StaffAccount {
        policy.require(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
        return change(id, expectedVersion) { account ->
            if (account.ncahpRegistration == registration) return@change
            val now = clock.nowMicros().atUtc()
            val by = ActorContext.current().userId?.value
            records.saveNcahpRegistration(id, registration, now, by)
            records.update(id, expectedVersion, status = null, now, by)
        }
    }

    /** Runs [work] on the account at [expectedVersion], with the staff held still, and returns the result. */
    private fun change(
        id: UserId,
        expectedVersion: Int,
        work: (StaffAccount) -> Unit,
    ): StaffAccount =
        checkNotNull(
            transactions.execute {
                users.lockStaff()
                val account = roster.account(id)
                if (account.version != expectedVersion) throw StaleVersion()
                work(account)
                roster.account(id)
            },
        )
}
