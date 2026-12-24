package com.labos.quality.internal.app

import com.labos.instruments.AnalyzerId
import com.labos.instruments.Analyzers
import com.labos.platform.Entitlements
import com.labos.platform.IST
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.quality.internal.QualityFeatures
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.db.LisVerificationRepository
import com.labos.quality.internal.domain.LisVerification
import com.labos.quality.internal.domain.VerificationRules
import com.labos.quality.internal.domain.VerifiedValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** A verification with its site's name. */
internal data class VerificationRecord(
    val verification: LisVerification,
    val siteName: String,
)

/** A site's verification calendar: when its last run reviewed as passed was made, and when the next is due; null for none yet. */
internal data class VerificationDue(
    val siteId: SiteId,
    val siteName: String,
    val lastPassed: LocalDate?,
    val nextDue: LocalDate?,
)

/** The latest verifications, and when each site's next is due. */
internal data class VerificationOverview(
    val items: List<VerificationRecord>,
    val sites: List<VerificationDue>,
)

/** A verification with every value it compared, and the names of the analyzers that sent them. */
internal data class VerificationDetails(
    val record: VerificationRecord,
    val values: List<VerifiedValue>,
    val analyzerNames: Map<AnalyzerId, String>,
)

/** The lab's LIS verifications, for those who see them at the sites they work at (ADR-085). */
@Service
internal class FindLisVerifications(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val analyzers: Analyzers,
    private val verifications: LisVerificationRepository,
) {
    @Transactional(readOnly = true)
    fun overview(): VerificationOverview {
        require()
        val visibleSites = sites.all().filter { policy.allows(QualityPermissions.VIEW_VERIFICATIONS, it.id) }
        val names = visibleSites.associate { it.id to it.name }
        val lastPassed = verifications.lastPassed()
        return VerificationOverview(
            items =
                verifications
                    .latest(LATEST)
                    .filter { it.siteId in names }
                    .map { VerificationRecord(it, names.getValue(it.siteId)) },
            sites =
                visibleSites.map { site ->
                    val last = lastPassed[site.id]?.atZone(IST)?.toLocalDate()
                    VerificationDue(site.id, site.name, last, last?.let(VerificationRules::nextDue))
                },
        )
    }

    @Transactional(readOnly = true)
    fun one(id: UUID): VerificationDetails {
        require()
        val verification =
            verifications.find(id)?.takeIf { policy.allows(QualityPermissions.VIEW_VERIFICATIONS, it.siteId) }
                ?: throw ResourceNotFound("lis-verification")
        val values = verifications.values(id)
        return VerificationDetails(
            record = VerificationRecord(verification, sites.find(verification.siteId)?.name.orEmpty()),
            values = values,
            analyzerNames = analyzers.find(values.map { it.analyzerId }.toSet()).mapValues { it.value.name },
        )
    }

    private fun require() {
        entitlements.requireReadable(QualityFeatures.LIS_VERIFICATION)
        policy.require(QualityPermissions.VIEW_VERIFICATIONS, Purpose.QUALITY)
    }

    private companion object {
        /** The runs listed: two a year at each site leaves years of them. */
        const val LATEST = 100
    }
}
