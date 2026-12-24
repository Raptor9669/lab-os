package com.labos.quality.internal.app

import com.labos.catalog.TestId
import com.labos.catalog.Tests
import com.labos.platform.Entitlements
import com.labos.platform.FileStore
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.todayInIst
import com.labos.quality.Accreditations
import com.labos.quality.ReportAccreditation
import com.labos.quality.internal.QualityFeatures
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.db.AccreditationRepository
import com.labos.quality.internal.domain.Accreditation
import com.labos.quality.internal.domain.AccreditationStatus
import com.labos.quality.internal.domain.ScopeEntry
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** A test as a scope names it: its code and name while the lab can order it. */
internal data class ScopeTest(
    val id: TestId,
    val code: String?,
    val name: String?,
)

/** A test in or once in a scope, named, with when it was added and removed. */
internal data class ScopeItem(
    val test: ScopeTest,
    val entry: ScopeEntry,
)

/** An accreditation as its screen shows it: its site, its status today, and its scope now and before. */
internal data class AccreditationRecord(
    val accreditation: Accreditation,
    val siteName: String,
    val status: AccreditationStatus,
    val scope: List<ScopeItem>,
    val removed: List<ScopeItem>,
)

/** The lab's accreditations, for those who see them at the sites they work at (ADR-084). */
@Service
internal class FindAccreditations(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val tests: Tests,
    private val accreditations: AccreditationRepository,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun all(): List<AccreditationRecord> {
        require()
        val visible = accreditations.all().filter { policy.allows(QualityPermissions.VIEW_ACCREDITATIONS, it.siteId) }
        return records(visible)
    }

    @Transactional(readOnly = true)
    fun one(id: UUID): AccreditationRecord {
        require()
        val accreditation =
            accreditations.find(id)?.takeIf { policy.allows(QualityPermissions.VIEW_ACCREDITATIONS, it.siteId) }
                ?: throw ResourceNotFound("accreditation")
        return records(listOf(accreditation)).single()
    }

    private fun require() {
        entitlements.requireReadable(QualityFeatures.ACCREDITATION)
        policy.require(QualityPermissions.VIEW_ACCREDITATIONS, Purpose.QUALITY)
    }

    private fun records(list: List<Accreditation>): List<AccreditationRecord> {
        if (list.isEmpty()) return emptyList()
        val history = accreditations.history(list.map { it.id })
        val named = tests.approved(history.values.flatten().map { it.testId }.toSet())
        val siteNames = sites.all().associate { it.id to it.name }
        val today = clock.todayInIst()
        return list.map { accreditation ->
            val items =
                history[accreditation.id].orEmpty().map { entry ->
                    val test = named[entry.testId]
                    ScopeItem(ScopeTest(entry.testId, test?.code, test?.name), entry)
                }
            AccreditationRecord(
                accreditation = accreditation,
                siteName = siteNames[accreditation.siteId].orEmpty(),
                status = accreditation.statusOn(today),
                scope = items.filter { it.entry.removedAt == null }.sortedBy { it.test.code ?: it.test.id.value.toString() },
                removed = items.filter { it.entry.removedAt != null }.sortedByDescending { it.entry.removedAt },
            )
        }
    }
}

/** What reports may claim (ADR-084): read inside the report's own transaction, with no permission of its own. */
@Component
internal class AccreditationsForReports(
    private val entitlements: Entitlements,
    private val accreditations: AccreditationRepository,
    private val files: FileStore,
) : Accreditations {
    override fun forReport(
        siteId: SiteId,
        day: LocalDate,
    ): ReportAccreditation? {
        if (!entitlements.includes(QualityFeatures.ACCREDITATION)) return null
        val accreditation = accreditations.ofSite(siteId)?.takeIf { it.claimableOn(day) } ?: return null
        val symbol = checkNotNull(accreditation.symbol) { "A claimable accreditation has its symbol" }
        return ReportAccreditation(accreditation.certificateNumber, files.read(symbol.file), accreditations.scope(accreditation.id))
    }
}
