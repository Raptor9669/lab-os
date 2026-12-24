package com.labos.orders.internal.app

import com.labos.orders.VisitId
import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.BackEntryReviewed
import com.labos.orders.internal.domain.BackEntryRules
import com.labos.orders.internal.domain.InvalidBackEntryReview
import com.labos.orders.internal.domain.Visit
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.Sites
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * The lab admin's review of work back-entered after an outage (ADR-092): the back-entered visits
 * at their sites not yet reviewed, and marking one reviewed, with a note if they have one.
 */
@Service
internal class BackEntryReviews(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val visits: VisitRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** The back-entered visits awaiting review, the earliest entered first, at most [MAX_LISTED]. */
    @Transactional(readOnly = true)
    fun awaiting(): Listing<Visit> {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.REVIEW_BACK_ENTRIES, Purpose.QUALITY)
        val visible = sites.all().map { it.id }.filter { policy.allows(OrdersPermissions.REVIEW_BACK_ENTRIES, it) }
        return if (visible.isEmpty()) Listing.none() else Listing.first(MAX_LISTED) { visits.awaitingReview(visible, it) }
    }

    /** Marks back-entered visit [id] reviewed, with [note] if given. */
    @Transactional
    fun review(
        id: VisitId,
        note: String?,
    ): Visit {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.REVIEW_BACK_ENTRIES, Purpose.QUALITY)
        val visit =
            visits.lock(id)?.takeIf { it.backEntry != null && policy.allows(OrdersPermissions.REVIEW_BACK_ENTRIES, it.siteId) }
                ?: throw ResourceNotFound("visit")
        if (checkNotNull(visit.backEntry).reviewed) throw BackEntryReviewed()
        val cleaned = note?.trim()?.takeIf { it.isNotEmpty() }
        if (cleaned != null && cleaned.length > BackEntryRules.MAX_NOTE) throw InvalidBackEntryReview(listOf(FieldError(NOTE, "Size")))

        val now = clock.nowMicros()
        val by = checkNotNull(ActorContext.current().userId) { "Staff review back-entered visits" }
        visits.reviewBackEntry(visit.id, now, by, cleaned)
        auditLog.record(
            AuditEntry(
                "orders.visit.back-entry-reviewed",
                "orders.visit",
                visit.id.value,
                Purpose.QUALITY,
                // The note stays with the visit: the trail holds IDs.
                mapOf("number" to visit.number, "noted" to (cleaned != null)),
            ),
        )
        return checkNotNull(visits.find(visit.id))
    }

    private companion object {
        const val MAX_LISTED = 200
        const val NOTE = "note"
    }
}
