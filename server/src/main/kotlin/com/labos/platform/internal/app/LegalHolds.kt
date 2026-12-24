package com.labos.platform.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.HeldPatients
import com.labos.platform.Ids
import com.labos.platform.InvalidInput
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.RetentionEntry
import com.labos.platform.RetentionSchedule
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.db.LegalHoldRepository
import com.labos.platform.internal.db.RetentionRunRepository
import com.labos.platform.internal.retention.LegalHold
import com.labos.platform.internal.retention.RetentionProperties
import com.labos.platform.internal.retention.RetentionRun
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** A hold as asked for: on [patientId]'s records, or on every record of [scheduleKey]. */
internal data class LegalHoldForm(
    val patientId: UUID?,
    val scheduleKey: String?,
    val reason: String,
    val reference: String?,
)

/** A hold with the names a screen shows. */
internal data class LegalHoldDetails(
    val hold: LegalHold,
    val patientNumber: String?,
    val placedByName: String?,
    val releasedByName: String?,
)

/** How the schedule stands for the lab: its entries, whether anything is deleted, and the latest run. */
internal data class RetentionStanding(
    val entries: List<RetentionEntry>,
    val deleting: Boolean,
    val latestRun: RetentionRun?,
)

/**
 * The lab admin's legal holds, and what the retention engine found (ADR-115, plan §4.7). A hold
 * keeps records past their period for a case, a notice or an authority's order. It is placed and
 * released with a reason, and never deleted.
 */
@Service
internal class LegalHolds(
    private val policy: Policy,
    private val holds: LegalHoldRepository,
    private val runs: RetentionRunRepository,
    private val patients: HeldPatients,
    private val schedule: RetentionSchedule,
    private val properties: RetentionProperties,
    private val names: StaffNames,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun all(): List<LegalHoldDetails> {
        allowed()
        return details(holds.all())
    }

    @Transactional(readOnly = true)
    fun standing(): RetentionStanding {
        allowed()
        return RetentionStanding(schedule.entries, properties.delete, runs.latest())
    }

    @Transactional
    fun place(form: LegalHoldForm): LegalHoldDetails {
        allowed()
        val reason = form.reason.trim()
        val reference = form.reference?.trim()?.ifEmpty { null }
        val errors =
            listOfNotNull(
                textProblem("reason", reason, MAX_REASON),
                reference?.let { textProblem("reference", it, MAX_REFERENCE) },
                FieldError("scheduleKey", "OneOf").takeIf { (form.patientId == null) == (form.scheduleKey == null) },
                FieldError("scheduleKey", "Unknown").takeIf { form.scheduleKey?.let(schedule::entry) == null && form.scheduleKey != null },
            )
        if (errors.isNotEmpty()) throw InvalidLegalHold(errors)
        form.patientId?.let { if (it !in patients.numbers(setOf(it))) throw ResourceNotFound("identity.patient") }
        // Waits for a batch being deleted now, so once a hold is placed nothing it covers goes.
        holds.lock()
        val hold = LegalHold(Ids.new(), form.patientId, form.scheduleKey, reason, reference, clock.nowMicros(), staff())
        holds.insert(hold)
        audit("platform.legal-hold.placed", hold)
        return details(listOf(hold)).single()
    }

    @Transactional
    fun release(
        id: UUID,
        reason: String,
    ): LegalHoldDetails {
        allowed()
        val given = reason.trim()
        textProblem("reason", given, MAX_REASON)?.let { throw InvalidLegalHold(listOf(it)) }
        val hold = holds.findForUpdate(id) ?: throw ResourceNotFound("platform.legal-hold")
        if (hold.release != null) throw LegalHoldReleased()
        val release = LegalHold.Release(clock.nowMicros(), staff(), given)
        holds.release(id, release)
        audit("platform.legal-hold.released", hold)
        return details(listOf(hold.copy(release = release))).single()
    }

    private fun details(listed: List<LegalHold>): List<LegalHoldDetails> {
        val numbers = patients.numbers(listed.mapNotNull { it.patientId }.toSet())
        val staff = names.of(listed.flatMap { listOfNotNull(it.placedBy, it.release?.by) }.toSet())
        return listed.map { LegalHoldDetails(it, numbers[it.patientId], staff[it.placedBy], it.release?.let { end -> staff[end.by] }) }
    }

    private fun textProblem(
        field: String,
        text: String,
        max: Int,
    ): FieldError? =
        when {
            text.isEmpty() -> FieldError(field, "NotBlank")
            text.length > max -> FieldError(field, "Size")
            else -> null
        }

    private fun allowed() = policy.require(PlatformPermissions.MANAGE_RETENTION, Purpose.STATUTORY)

    private fun staff(): UserId = checkNotNull(ActorContext.current().userId) { "A person places and releases a hold" }

    private fun audit(
        action: String,
        hold: LegalHold,
    ) = auditLog.record(
        AuditEntry(
            action = action,
            entityType = "platform.legal-hold",
            entityId = hold.id,
            purpose = Purpose.STATUTORY,
            detail = mapOf("patientId" to hold.patientId, "scheduleKey" to hold.scheduleKey),
        ),
    )

    companion object {
        const val MAX_REASON = 500
        const val MAX_REFERENCE = 100
    }
}

internal class InvalidLegalHold(
    errors: List<FieldError>,
) : InvalidInput("PLATFORM_LEGAL_HOLD_INVALID", "The legal hold can't be saved as asked", errors)

internal class LegalHoldReleased : BusinessRuleViolation("PLATFORM_LEGAL_HOLD_RELEASED", "The legal hold was already released")
