package com.labos.reporting.internal.app

import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.identity.events.PatientsMerged
import com.labos.identity.events.PatientsUnmerged
import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.orders.events.VisitPatientCorrected
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.Sites
import com.labos.platform.StaleVersion
import com.labos.platform.TenantEventListener
import com.labos.platform.nowMicros
import com.labos.reporting.ReportVersionId
import com.labos.reporting.events.ReportAuthorised
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.OutdatedReport
import com.labos.reporting.internal.db.OutdatedVersionRepository
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.domain.OutdatedReason
import com.labos.reporting.internal.domain.OutdatedReason.EARLIER_RESULTS
import com.labos.reporting.internal.domain.OutdatedReason.PATIENT_DETAILS
import com.labos.reporting.internal.domain.OutdatedReason.REFERENCE_RANGES
import com.labos.reporting.internal.domain.OutdatedVersion
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.domain.ReportVersion
import com.labos.reporting.internal.domain.ReportVersionStatus
import com.labos.reporting.internal.domain.hasEarlierResultsOf
import com.labos.reporting.internal.domain.hasPatientOf
import com.labos.results.events.PatientResultsMoved
import com.labos.results.events.ResultRangesCorrected
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant

/**
 * Finds the signed reports that a corrected patient record, an undone merge or a corrected range leaves saying
 * something else than the lab's records do (REQ-REPT-033, ADR-103, ADR-059), as the system. It
 * compares what the version in force printed with what the report would print now, and never
 * changes the version: a signatory decides, in [DecideOutdatedReports].
 */
@Service
internal class CheckSignedReports(
    private val visits: Visits,
    private val patients: Patients,
    private val reports: ReportRepository,
    private val versions: ReportVersionRepository,
    private val outdated: OutdatedVersionRepository,
    private val contents: ReportContents,
    private val auditLog: AuditLog,
    private val mapper: JsonMapper,
) {
    /**
     * Checks [visitId]'s report after its patient's details were corrected at [at]. A [clinical]
     * correction, of the sex or birth date, outdates a version signed before it even when it prints
     * the same age: its values were read against the earlier details.
     */
    @Transactional
    fun corrected(
        visitId: VisitId,
        clinical: Boolean,
        at: Instant,
    ) = check(visitId, setOf(PATIENT_DETAILS), at, readAgainst = if (clinical) at else null)

    /** Checks [visitId]'s report after a reference range its results were read against was corrected at [at] (ADR-145). */
    @Transactional
    fun rangesCorrected(
        visitId: VisitId,
        at: Instant,
    ) = check(visitId, setOf(REFERENCE_RANGES), at)

    /**
     * Checks every report of the person or people the records [one] and [other] now are, joined, parted
     * or a visit moved between them at [at].
     */
    @Transactional
    fun regrouped(
        one: PatientId,
        other: PatientId,
        at: Instant,
    ) {
        val records = setOf(one, other).flatMap { patients.records(it)?.all.orEmpty() }.toSet()
        visits.idsOf(records).forEach { check(it, setOf(EARLIER_RESULTS), at) }
    }

    /**
     * Checks a version signed at [at], in case its records changed while it was being signed. It only
     * adds reasons: a correction heard before the signature may have given one.
     */
    @Transactional
    fun signed(
        visitId: VisitId,
        at: Instant,
    ) = check(visitId, OutdatedReason.entries.toSet(), at, clears = false)

    private fun check(
        visitId: VisitId,
        reasons: Set<OutdatedReason>,
        at: Instant,
        readAgainst: Instant? = null,
        clears: Boolean = true,
    ) {
        // The report's lock keeps two changes heard at once, and a signature, from crossing.
        val report = reports.lockByVisit(visitId) ?: return
        val version = versions.ofReport(report.id).lastOrNull { it.status == ReportVersionStatus.AUTHORISED } ?: return
        val found = reasons intersect outdatedBy(report, version, readAgainst)
        val known = outdated.find(version.id)
        val now = known?.rechecked(if (clears) reasons else found, found, at) ?: OutdatedVersion(version.id, found, at, version = 1)
        when {
            now == known || (known == null && found.isEmpty()) -> return
            known == null -> outdated.insert(now)
            else -> outdated.update(now)
        }
        if (now.reasons.isNotEmpty()) {
            auditLog.record(AuditEntry("reporting.report.outdated", TrackReports.ENTITY, report.id.value, Purpose.CARE, auditDetail(now)))
        }
    }

    /**
     * Every reason [version] of [report] is outdated; the first two when its model wasn't kept
     * (ADR-077), as nothing then shows what it printed.
     */
    private fun outdatedBy(
        report: Report,
        version: ReportVersion,
        readAgainst: Instant?,
    ): Set<OutdatedReason> {
        val content = contents.of(report, earlierResults = EARLIER_COMPARED)
        val ranges = if (content.tests.any { it.result?.rangesCorrected == true }) setOf(REFERENCE_RANGES) else emptySet()
        val signed =
            versions.modelOf(version.id)?.let { mapper.readValue(it, ReportModel::class.java) }
                ?: return ranges + PATIENT_DETAILS + EARLIER_RESULTS
        val now = ReportModel.of(content, preview = false)
        // Results marks the tests read against earlier details too, but may hear of a correction after this does.
        val readEarlier = readAgainst?.isAfter(version.signedAt) == true || content.tests.any { it.result?.patientCorrected == true }
        return buildSet {
            addAll(ranges)
            if (readEarlier || !signed.hasPatientOf(now)) add(PATIENT_DETAILS)
            if (!signed.hasEarlierResultsOf(now)) add(EARLIER_RESULTS)
        }
    }

    private companion object {
        /** Far more than a report shows, so results that came in since don't hide one it showed. */
        const val EARLIER_COMPARED = 100
    }
}

private fun auditDetail(outdated: OutdatedVersion): Map<String, Any> =
    mapOf(
        "version" to outdated.versionId.value,
        "patientDetails" to (PATIENT_DETAILS in outdated.reasons),
        "earlierResults" to (EARLIER_RESULTS in outdated.reasons),
        "referenceRanges" to (REFERENCE_RANGES in outdated.reasons),
    )

/** An outdated report, with the visit it is for. */
internal data class OutdatedReportRow(
    val report: OutdatedReport,
    val visit: VisitSummary,
)

/**
 * The signed reports [CheckSignedReports] found outdated, for the signatories who may amend them: each
 * is amended (ADR-073), which takes it off the list, or kept as signed with a reason.
 */
@Service
internal class DecideOutdatedReports(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val visits: Visits,
    private val reports: ReportRepository,
    private val versions: ReportVersionRepository,
    private val outdated: OutdatedVersionRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Those at the sites the signatory amends reports at, the longest waiting first. */
    @Transactional(readOnly = true)
    fun waiting(): Listing<OutdatedReportRow> {
        allowed()
        val theirs = sites.all().map { it.id }.filter { policy.allows(ReportingPermissions.AMEND, it) }
        if (theirs.isEmpty()) return Listing.none()
        return Listing.first(LIST_SIZE) { outdated.waiting(theirs, it) }.map { found ->
            val byId = visits.find(found.map { it.visitId }.toSet())
            found.map { OutdatedReportRow(it, checkNotNull(byId[it.visitId]) { "A report's visit is the lab's" }) }
        }
    }

    /** Keeps outdated [versionId], as the signatory saw it at [expectedVersion], as it was signed, for [reason]. */
    @Transactional
    fun keep(
        versionId: ReportVersionId,
        expectedVersion: Int,
        reason: String,
    ) {
        allowed()
        val by = checkNotNull(ActorContext.current().userId) { "A signatory keeps a report as signed" }
        val kept = OutdatedVersion.Kept.of(reason, clock.nowMicros(), by)
        val report =
            versions.find(versionId)?.let { reports.lock(it.reportId) }?.takeIf { policy.allows(ReportingPermissions.AMEND, it.siteId) }
                ?: throw ResourceNotFound("outdated report")
        val found = outdated.find(versionId) ?: throw ResourceNotFound("outdated report")
        if (found.version != expectedVersion) throw StaleVersion()
        outdated.update(found.keptAsSigned(kept))
        // The reason stays with the version: the trail holds IDs, never what was wrong.
        auditLog.record(
            AuditEntry(
                "reporting.report.kept-as-signed",
                TrackReports.ENTITY,
                report.id.value,
                Purpose.CARE,
                auditDetail(found),
            ),
        )
    }

    private fun allowed() {
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.AMEND, Purpose.CARE)
    }

    private companion object {
        const val LIST_SIZE = 200
    }
}

/**
 * Hears of corrected visits from orders, of merges and undone merges from identity, of results moved to
 * another patient or read against a corrected range, and of signed versions.
 */
@Component
internal class OutdatedReportsListener(
    private val check: CheckSignedReports,
) {
    @TenantEventListener
    fun on(event: VisitPatientCorrected) = check.corrected(event.visitId, event.clinical, event.occurredAt)

    @TenantEventListener
    fun on(event: PatientsMerged) = check.regrouped(event.keptPatientId, event.mergedPatientId, event.occurredAt)

    @TenantEventListener
    fun on(event: PatientsUnmerged) = check.regrouped(event.keptPatientId, event.mergedPatientId, event.occurredAt)

    @TenantEventListener
    fun on(event: PatientResultsMoved) = check.regrouped(event.from, event.to, event.occurredAt)

    @TenantEventListener
    fun on(event: ResultRangesCorrected) = check.rangesCorrected(event.visitId, event.occurredAt)

    @TenantEventListener
    fun on(event: ReportAuthorised) = check.signed(event.visitId, event.occurredAt)
}
