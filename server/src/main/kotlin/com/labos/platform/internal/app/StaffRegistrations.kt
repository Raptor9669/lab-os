package com.labos.platform.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.InvalidInput
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaffNames
import com.labos.platform.StandardRole
import com.labos.platform.UserId
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.db.AppUserRepository
import com.labos.platform.internal.db.NcahpRegistrationRepository
import com.labos.platform.internal.db.RoleGrantRepository
import com.labos.platform.internal.db.StaffProfileRepository
import com.labos.platform.internal.db.StaffTrainingRepository
import com.labos.platform.nowMicros
import com.labos.platform.todayInIst
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A technologist's registration with the allied and healthcare council (ADR-117). It always has an end: it lasts 5 years. */
internal data class NcahpRegistration(
    val number: String,
    val validUntil: LocalDate,
) {
    companion object {
        private val SPACES = Regex("\\s+")

        /** [number] as the registry keeps it; refused when it isn't one. */
        fun of(
            number: String,
            validUntil: LocalDate,
        ): NcahpRegistration {
            val cleaned = number.trim().replace(SPACES, " ")
            if (!StaffProfileRules.COUNCIL_NUMBER.matches(cleaned)) {
                throw InvalidStaffRegistration(listOf(FieldError("number", if (cleaned.isEmpty()) "Required" else "Format")))
            }
            return NcahpRegistration(cleaned, validUntil)
        }
    }
}

/** Training as its certificate gives it. */
internal data class TrainingDone(
    val title: String,
    val provider: String,
    val completedOn: LocalDate,
    val minutes: Int,
)

internal data class StaffTraining(
    val id: UUID,
    val userId: UserId,
    val done: TrainingDone,
    val recordedAt: Instant,
    val recordedBy: UserId,
    val struck: Strike? = null,
) {
    data class Strike(
        val at: Instant,
        val by: UserId,
        val reason: String,
    )
}

/** A staff member's training, and how much of it counts towards the year's hours. */
internal data class TrainingRecord(
    val items: List<StaffTraining>,
    val names: Map<UserId, String>,
    val minutesInYear: Int,
)

/** How a registration stands today. */
internal enum class RegistrationStanding(
    val code: String,
) {
    VALID("valid"),

    /** It ends within [StaffRegistrations.WARNING_DAYS] days. */
    EXPIRING("expiring"),
    EXPIRED("expired"),
    ;

    companion object {
        fun of(
            validUntil: LocalDate?,
            today: LocalDate,
        ): RegistrationStanding =
            when {
                validUntil == null -> VALID
                validUntil < today -> EXPIRED
                validUntil <= today.plusDays(StaffRegistrations.WARNING_DAYS) -> EXPIRING
                else -> VALID
            }
    }
}

/** One staff member's registrations; [council] and [ncahp] are null where the lab recorded none. */
internal data class StaffRegistrationLine(
    val userId: UserId,
    val name: String,
    val technologist: Boolean,
    val council: Registration?,
    val ncahp: Registration?,
    val minutesInYear: Int,
) {
    data class Registration(
        val validUntil: LocalDate?,
        val standing: RegistrationStanding,
    )
}

/**
 * The professional registrations of the lab's staff, and the training technologists do to keep
 * theirs (ADR-117, plan §4.3). A registration that has ended or is about to is what the lab admin
 * looks for here.
 */
@Service
internal class StaffRegistrations(
    private val policy: Policy,
    private val users: AppUserRepository,
    private val grants: RoleGrantRepository,
    private val profiles: StaffProfileRepository,
    private val registrations: NcahpRegistrationRepository,
    private val training: StaffTrainingRepository,
    private val names: StaffNames,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Active staff who are technologists or signatories, or have a registration recorded, in name order. */
    @Transactional(readOnly = true)
    fun all(): List<StaffRegistrationLine> {
        policy.require(PlatformPermissions.VIEW_STAFF, Purpose.STATUTORY)
        val today = clock.todayInIst()
        val staff = training.activeStaff()
        val ids = staff.map { it.first }
        val roles = grants.unrevokedGrantsOf(ids).mapValues { (_, held) -> held.values.map { it.role }.toSet() }
        val councils = profiles.findAll(ids).mapValues { it.value.councilRegistration }
        val ncahp = registrations.findAll(ids)
        val minutes = minutesInYear(ids, today)
        return staff
            .map { (id, name) ->
                StaffRegistrationLine(
                    id,
                    name,
                    technologist = StandardRole.TECHNOLOGIST in roles[id].orEmpty(),
                    council =
                        councils[id]?.let {
                            StaffRegistrationLine.Registration(it.validUntil, RegistrationStanding.of(it.validUntil, today))
                        },
                    ncahp =
                        ncahp[id]?.let {
                            StaffRegistrationLine.Registration(it.validUntil, RegistrationStanding.of(it.validUntil, today))
                        },
                    minutesInYear = minutes[id] ?: 0,
                )
            }.filter { it.technologist || StandardRole.SIGNATORY in roles[it.userId].orEmpty() || it.council != null || it.ncahp != null }
    }

    @Transactional(readOnly = true)
    fun trainingOf(user: UserId): TrainingRecord {
        policy.require(PlatformPermissions.VIEW_STAFF, Purpose.STATUTORY)
        requireStaff(user)
        return record(user)
    }

    @Transactional
    fun recordTraining(
        user: UserId,
        done: TrainingDone,
    ): StaffTraining {
        policy.require(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
        requireStaff(user)
        val cleaned = done.copy(title = done.title.trim(), provider = done.provider.trim())
        val errors =
            listOfNotNull(
                FieldError("title", "Size").takeIf { cleaned.title.length !in 1..MAX_NAME },
                FieldError("provider", "Size").takeIf { cleaned.provider.length !in 1..MAX_NAME },
                FieldError("completedOn", "InFuture").takeIf { cleaned.completedOn > clock.todayInIst() },
                FieldError("minutes", "Range").takeIf { cleaned.minutes !in MINUTES },
            )
        if (errors.isNotEmpty()) throw InvalidStaffRegistration(errors)
        val recorded = StaffTraining(Ids.new(), user, cleaned, clock.nowMicros(), actor())
        training.insert(recorded)
        audit("platform.staff-training.recorded", recorded)
        return recorded
    }

    @Transactional
    fun strikeOut(
        user: UserId,
        id: UUID,
        reason: String,
    ): StaffTraining {
        policy.require(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
        val given = reason.trim()
        if (given.length !in 1..MAX_REASON) throw InvalidStaffRegistration(listOf(FieldError("reason", "Size")))
        val recorded = training.findForUpdate(user, id) ?: throw ResourceNotFound("platform.staff-training")
        if (recorded.struck != null) throw TrainingStruckOut()
        val strike = StaffTraining.Strike(clock.nowMicros(), actor(), given)
        training.strikeOut(id, strike)
        audit("platform.staff-training.struck-out", recorded)
        return recorded.copy(struck = strike)
    }

    /** The display names of whoever recorded or struck out [recorded]. */
    fun namesFor(recorded: Collection<StaffTraining>): Map<UserId, String> =
        names.of(recorded.flatMap { listOfNotNull(it.recordedBy, it.struck?.by) }.toSet())

    private fun record(user: UserId): TrainingRecord {
        val items = training.of(user, MAX_LISTED)
        return TrainingRecord(items, namesFor(items), minutesInYear(listOf(user), clock.todayInIst())[user] ?: 0)
    }

    /** What was completed in the twelve months to [today]. */
    private fun minutesInYear(
        ids: List<UserId>,
        today: LocalDate,
    ): Map<UserId, Int> = training.minutes(ids, after = today.minusYears(1), until = today)

    private fun requireStaff(user: UserId) {
        users.findById(user) ?: throw ResourceNotFound(StaffRoster.STAFF_MEMBER)
    }

    private fun actor(): UserId = checkNotNull(ActorContext.current().userId) { "Only staff keep the registry" }

    private fun audit(
        action: String,
        recorded: StaffTraining,
    ) = auditLog.record(
        AuditEntry(
            action,
            "platform.staff-training",
            recorded.id,
            Purpose.STATUTORY,
            mapOf("userId" to recorded.userId.value, "minutes" to recorded.done.minutes),
        ),
    )

    companion object {
        /** How long before a registration ends the lab admin is warned. */
        const val WARNING_DAYS = 90L

        /** The training the council asks for each year: 15 hours (plan §4.3). */
        const val MINUTES_NEEDED = 15 * 60
        val MINUTES = 15..6000
        const val MAX_NAME = 200
        const val MAX_REASON = 500
        const val MAX_LISTED = 200
    }
}

internal class InvalidStaffRegistration(
    errors: List<FieldError>,
) : InvalidInput("PLATFORM_STAFF_REGISTRATION_INVALID", "The registration or training can't be saved as asked", errors)

internal class TrainingStruckOut : BusinessRuleViolation("PLATFORM_TRAINING_STRUCK_OUT", "The training was already struck out")
