package com.labos.specimen.internal.app

import com.labos.platform.Entitlements
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.RejectionRepository
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.domain.Period
import com.labos.specimen.internal.domain.RejectionReason
import com.labos.specimen.internal.domain.RejectionSummary
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

/**
 * The rejections at the staff member's sites (ADR-063): the samples still to recollect
 * (REQ-SPEC-007), and the rejection rate (REQ-SPEC-008). A rejection elsewhere is none to them.
 */
@Service
internal class FindRejections(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val specimens: SpecimenRepository,
    private val rejections: RejectionRepository,
    private val findSpecimens: FindSpecimens,
) {
    /** The rejected samples whose task is open, the oldest rejection first, at most [MAX_LISTED]. */
    @Transactional(readOnly = true)
    fun toRecollect(): Listing<SpecimenDetails> {
        val visible = visibleSites()
        if (visible.isEmpty()) return Listing.none()
        return Listing.first(MAX_LISTED) { specimens.toRecollect(visible, it) }.map(findSpecimens::details)
    }

    /** The samples received from [from] to [until], days in India, and the rejections among them. */
    @Transactional(readOnly = true)
    fun summary(
        from: LocalDate,
        until: LocalDate,
    ): RejectionSummary {
        val visible = visibleSites()
        val period = Period.of(from, until)
        if (visible.isEmpty()) return RejectionSummary(period, 0, emptyList())
        val reasons =
            rejections
                .rejectedByReason(visible, period.start, period.end)
                .toList()
                .sortedWith(compareByDescending<Pair<RejectionReason, Int>> { it.second }.thenBy { it.first.ordinal })
        return RejectionSummary(period, rejections.received(visible, period.start, period.end), reasons)
    }

    private fun visibleSites(): List<SiteId> {
        entitlements.requireReadable(SpecimenFeatures.SAMPLES)
        policy.require(SpecimenPermissions.VIEW_SAMPLES, Purpose.CARE)
        return sites.all().map { it.id }.filter { policy.allows(SpecimenPermissions.VIEW_SAMPLES, it) }
    }

    private companion object {
        const val MAX_LISTED = 200
    }
}
