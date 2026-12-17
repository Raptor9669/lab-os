package com.labos.platform.internal.app

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.DeviceId
import com.labos.platform.Ids
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.TenantToken
import com.labos.platform.UserId
import com.labos.platform.internal.db.AppUserRepository
import com.labos.platform.internal.db.DeviceShiftRepository
import com.labos.platform.internal.db.OpenShift
import com.labos.platform.internal.db.SharedDeviceRepository
import com.labos.platform.internal.db.TenantRepository
import com.labos.platform.internal.db.UserStatus
import com.labos.platform.internal.db.jooq.tables.records.DeviceShiftRecord
import com.labos.platform.internal.db.jooq.tables.records.SharedDeviceRecord
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** The signed-in person asking, as their session knows them. */
internal data class ShiftOwner(
    val userId: UserId,
    /** When they last signed in fully. */
    val signedInAt: Instant,
    /** When that sign-in's session ends, and so any shift it starts. */
    val sessionEndsAt: Instant,
    /** Whether this session is that full sign-in, rather than one started with a PIN. */
    val fullSignIn: Boolean,
)

/** Someone on shift at a PC: only their name, for the lock screen. */
internal data class ShiftHolder(
    val shiftId: UUID,
    val displayName: String,
    val triesLeft: Int,
)

internal data class YourShift(
    val shiftId: UUID,
    val endsAt: Instant,
    val fromThisSignIn: Boolean,
)

/** The shared PC a browser is, who is on shift at it, and, with a session, the person's own shift. */
internal data class ThisDevice(
    val id: UUID,
    val name: String,
    val shifts: List<ShiftHolder>,
    val yourShift: YourShift?,
    /** With a session only: whether it was started with a PIN. */
    val pinSession: Boolean?,
)

/** A PIN that opened a shift: who the new session is for, and the shift and PC it came from. */
internal data class UnlockedShift(
    val identity: StaffIdentity,
    val shiftId: UUID,
    val deviceId: UUID,
)

/**
 * Shifts on shared PCs (ADR-060, REQ-SEC-009, guide §8.3). After a full sign-in a person sets a
 * PIN for the PC; until that sign-in's session would end, the PIN alone starts a session as them
 * there. A PIN is checked with its shift's row locked, and the fifth wrong one locks it; the count
 * and the lock commit although the request fails, so each try runs in a transaction of its own.
 * Every try is audited: a wrong one as the PC, a right one as the person.
 */
@Service
internal class DeviceShifts(
    private val devices: SharedDeviceRepository,
    private val shifts: DeviceShiftRepository,
    private val users: AppUserRepository,
    private val tenants: TenantRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    /** The PC [token] is for, who is on shift there and, for [owner], their own shift. */
    fun thisDevice(
        token: TenantToken,
        owner: ShiftOwner?,
    ): ThisDevice =
        checkNotNull(
            readOnly.execute {
                val device = enrolled(token)
                val open = shifts.openAt(device.id, clock.nowMicros())
                val yours = owner?.let { open.firstOrNull { shift -> shift.shift.userId == it.userId.value } }
                ThisDevice(
                    device.id,
                    device.name,
                    open.map(::holder),
                    yours?.let { yourShift(it.shift, checkNotNull(owner)) },
                    owner?.fullSignIn?.not(),
                )
            },
        )

    /** Sets [owner]'s PIN for the PC [token] is for, in place of any shift of theirs there. */
    fun start(
        token: TenantToken,
        owner: ShiftOwner,
        pin: String,
    ): YourShift {
        if (!owner.fullSignIn) throw PinNeedsFullSignIn()
        SharedDeviceTerms.pinProblem(pin)?.let { throw InvalidPin(it) }
        // Hashing takes a while by design, so it runs before the transaction.
        val pinHash = checkNotNull(SharedDeviceTerms.pins.encode(pin))
        return checkNotNull(
            transactions.execute {
                val device = enrolled(token, lock = true)
                shifts.endOf(device.id, owner.userId, clock.nowMicros())
                val id = Ids.new()
                shifts.insert(id, device.id, owner.userId, pinHash, owner.signedInAt, owner.sessionEndsAt)
                audit("platform.shift.started", id, device)
                YourShift(id, owner.sessionEndsAt, fromThisSignIn = true)
            },
        )
    }

    /** Ends [owner]'s shift at the PC [token] is for, if one is open. */
    fun end(
        token: TenantToken,
        owner: ShiftOwner,
    ) {
        transactions.executeWithoutResult {
            val device = enrolled(token, lock = true)
            shifts.endOf(device.id, owner.userId, clock.nowMicros())?.let { audit("platform.shift.ended", it, device) }
        }
    }

    /** Opens shift [shiftId] at the PC [token] is for with [pin], or says why not. */
    fun unlock(
        token: TenantToken,
        shiftId: UUID,
        pin: String,
    ): UnlockedShift =
        when (val outcome = checkNotNull(transactions.execute { attempt(token, shiftId, pin) })) {
            is Attempt.Unlocked -> outcome.shift
            Attempt.Wrong -> throw WrongPin()
            Attempt.Locked -> throw PinLocked()
        }

    private fun attempt(
        token: TenantToken,
        shiftId: UUID,
        pin: String,
    ): Attempt {
        val device = enrolled(token)
        val now = clock.nowMicros()
        val shift = shifts.lockOpen(shiftId, device.id, now) ?: throw ResourceNotFound(SHIFT)
        val user = users.findById(UserId(shift.userId))?.takeIf { it.status == UserStatus.ACTIVE.code } ?: throw ResourceNotFound(SHIFT)
        if (shift.lockedAt != null) return Attempt.Locked
        if (!SharedDeviceTerms.pins.matches(pin, shift.pinHash)) return wrong(shift, device, now)
        shifts.recordTries(shift.id, 0, null)
        val tenantId = TenantContext.current()
        val tenantName = checkNotNull(tenants.findById(tenantId)) { "The tenant of a shared PC exists" }.displayName
        val membership = TenantMembership(tenantId, tenantName, UserId(user.id), user.displayName)
        ActorContext.runAs(Actor.user(membership.userId, SiteId(device.siteId))) { audit("platform.shift.unlocked", shift.id, device) }
        val identity = StaffIdentity(user.subject, listOf(membership), membership, shift.signedInAt.toInstant())
        return Attempt.Unlocked(UnlockedShift(identity, shift.id, device.id))
    }

    private fun wrong(
        shift: DeviceShiftRecord,
        device: SharedDeviceRecord,
        now: Instant,
    ): Attempt {
        val tries = shift.failedAttempts + 1
        val locked = tries >= SharedDeviceTerms.MAX_TRIES
        shifts.recordTries(shift.id, tries, now.takeIf { locked })
        ActorContext.runAs(Actor.device(DeviceId(device.id), SiteId(device.siteId))) {
            val action = if (locked) "platform.shift.locked" else "platform.shift.refused"
            audit(action, shift.id, device, mapOf("triesLeft" to SharedDeviceTerms.MAX_TRIES - tries))
        }
        return if (locked) Attempt.Locked else Attempt.Wrong
    }

    /** The PC [token] is for, if it is in use and of the current lab; [lock] holds its row until the transaction ends. */
    private fun enrolled(
        token: TenantToken,
        lock: Boolean = false,
    ): SharedDeviceRecord {
        if (token.tenantId != TenantContext.current()) throw DeviceNotEnrolled()
        return devices.inUseWithToken(token.hash, lock) ?: throw DeviceNotEnrolled()
    }

    private fun holder(open: OpenShift) =
        ShiftHolder(open.shift.id, open.displayName, SharedDeviceTerms.MAX_TRIES - open.shift.failedAttempts)

    private fun yourShift(
        shift: DeviceShiftRecord,
        owner: ShiftOwner,
    ) = YourShift(shift.id, shift.endsAt.toInstant(), fromThisSignIn = shift.signedInAt.toInstant() == owner.signedInAt && owner.fullSignIn)

    private fun audit(
        action: String,
        shift: UUID,
        device: SharedDeviceRecord,
        detail: Map<String, Any?> = emptyMap(),
    ) = auditLog.record(AuditEntry(action, SHIFT, shift, purpose = null, detail + ("deviceId" to device.id)))

    private sealed interface Attempt {
        data class Unlocked(
            val shift: UnlockedShift,
        ) : Attempt

        data object Wrong : Attempt

        data object Locked : Attempt
    }

    private companion object {
        const val SHIFT = "platform.device-shift"
    }
}
