package com.labos.platform.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.BusinessRuleViolation
import com.labos.platform.EmergencyAccess
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.InvalidInput
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.RestrictedKind
import com.labos.platform.RestrictedRecords
import com.labos.platform.SiteId
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.db.EmergencyAccessRepository
import com.labos.platform.nowMicros
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** One opening of a restricted record in an emergency, and its review. */
internal data class EmergencyAccessRecord(
    val id: UUID,
    val siteId: SiteId,
    val openedBy: UserId,
    val kind: RestrictedKind,
    val recordId: UUID,
    val visitNumber: String,
    val reason: String,
    val openedAt: Instant,
    val expiresAt: Instant,
    val review: Review? = null,
) {
    data class Review(
        val at: Instant,
        val by: UserId,
        val justified: Boolean,
        val note: String,
    )
}

/** An access with the names a screen shows, and whether the reader may review it. */
internal data class EmergencyAccessDetails(
    val access: EmergencyAccessRecord,
    val openedByName: String?,
    val reviewedByName: String?,
    val reviewable: Boolean,
)

/**
 * Emergency access to restricted records (ADR-116, plan §6.5): opened with a written reason for
 * [DURATION], one record at a time, and reviewed afterwards by someone else.
 */
@Service
internal class EmergencyAccesses(
    private val policy: Policy,
    // Asked for when used: the modules that own the records themselves depend on this service.
    private val restricted: ObjectProvider<RestrictedRecords>,
    private val accesses: EmergencyAccessRepository,
    private val names: StaffNames,
    private val auditLog: AuditLog,
    private val clock: Clock,
) : EmergencyAccess {
    @Transactional(readOnly = true)
    override fun openTo(
        kind: RestrictedKind,
        record: UUID,
    ): UUID? {
        val user = ActorContext.currentOrNull()?.userId ?: return null
        return accesses.open(user, kind, record, clock.instant())
    }

    @Transactional
    fun open(
        kind: RestrictedKind,
        recordId: UUID,
        reason: String,
    ): EmergencyAccessDetails {
        policy.require(PlatformPermissions.OPEN_IN_EMERGENCY, Purpose.CARE)
        val given = reason.trim()
        if (given.length !in MIN_REASON..MAX_TEXT) throw InvalidEmergencyAccess(FieldError("reason", "Size"))
        val record =
            restricted
                .single { it.kind == kind }
                .find(recordId)
                ?.takeIf { policy.allows(PlatformPermissions.OPEN_IN_EMERGENCY, it.siteId) }
                ?: throw ResourceNotFound("platform.restricted-record")
        if (record.seenByRole) throw EmergencyAccessNotNeeded()
        val now = clock.nowMicros()
        val access =
            EmergencyAccessRecord(
                Ids.new(),
                record.siteId,
                reader(),
                kind,
                recordId,
                record.visitNumber,
                given,
                now,
                now.plus(DURATION),
            )
        accesses.insert(access)
        audit("platform.emergency-access.opened", access, Purpose.CARE)
        return details(listOf(access)).single()
    }

    /** The lab's accesses, those waiting for a review first. */
    @Transactional(readOnly = true)
    fun all(): Listing<EmergencyAccessDetails> {
        policy.require(PlatformPermissions.REVIEW_EMERGENCY_ACCESS, Purpose.STATUTORY)
        return Listing.first(MAX_LISTED, accesses::listed).map(::details)
    }

    @Transactional
    fun review(
        id: UUID,
        justified: Boolean,
        note: String,
    ): EmergencyAccessDetails {
        policy.require(PlatformPermissions.REVIEW_EMERGENCY_ACCESS, Purpose.STATUTORY)
        val given = note.trim()
        if (given.length !in 1..MAX_TEXT) throw InvalidEmergencyAccess(FieldError("note", "Size"))
        val access = accesses.findForUpdate(id) ?: throw ResourceNotFound("platform.emergency-access")
        if (access.review != null) throw EmergencyAccessReviewed()
        if (access.openedBy == reader()) throw OwnEmergencyAccess()
        val review = EmergencyAccessRecord.Review(clock.nowMicros(), reader(), justified, given)
        accesses.review(id, review)
        audit("platform.emergency-access.reviewed", access, Purpose.STATUTORY, "justified" to justified)
        return details(listOf(access.copy(review = review))).single()
    }

    private fun details(listed: List<EmergencyAccessRecord>): List<EmergencyAccessDetails> {
        val staff = names.of(listed.flatMap { listOfNotNull(it.openedBy, it.review?.by) }.toSet())
        val reader = reader()
        return listed.map {
            EmergencyAccessDetails(
                it,
                staff[it.openedBy],
                it.review?.let { review -> staff[review.by] },
                reviewable = it.review == null && it.openedBy != reader,
            )
        }
    }

    private fun reader(): UserId = checkNotNull(ActorContext.current().userId) { "A person opens and reviews an emergency access" }

    private fun audit(
        action: String,
        access: EmergencyAccessRecord,
        purpose: Purpose,
        vararg more: Pair<String, Any?>,
    ) = auditLog.record(
        AuditEntry(
            action,
            "platform.emergency-access",
            access.id,
            purpose,
            mapOf("recordKind" to access.kind.code, "recordId" to access.recordId) + more,
        ),
    )

    companion object {
        val DURATION: Duration = Duration.ofHours(1)
        const val MIN_REASON = 10
        const val MAX_TEXT = 500
        const val MAX_LISTED = 200
    }
}

internal class InvalidEmergencyAccess(
    error: FieldError,
) : InvalidInput("PLATFORM_EMERGENCY_ACCESS_INVALID", "The emergency access can't be saved as asked", listOf(error))

internal class EmergencyAccessNotNeeded :
    BusinessRuleViolation("PLATFORM_EMERGENCY_ACCESS_NOT_NEEDED", "The staff member's role already shows them this record")

internal class EmergencyAccessReviewed :
    BusinessRuleViolation("PLATFORM_EMERGENCY_ACCESS_REVIEWED", "The emergency access was already reviewed")

internal class OwnEmergencyAccess :
    BusinessRuleViolation("PLATFORM_EMERGENCY_ACCESS_OWN", "Nobody reviews their own emergency access")
