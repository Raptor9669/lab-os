package com.labos.reporting.internal.db

import com.labos.orders.VisitId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.db.jooq.Tables.OUTDATED_VERSION
import com.labos.reporting.internal.db.jooq.Tables.REPORT
import com.labos.reporting.internal.db.jooq.Tables.REPORT_VERSION
import com.labos.reporting.internal.db.jooq.tables.records.OutdatedVersionRecord
import com.labos.reporting.internal.domain.OutdatedReason
import com.labos.reporting.internal.domain.OutdatedVersion
import com.labos.reporting.internal.domain.ReportVersionStatus
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant

/** An outdated version in force, with the report and visit it is for. */
internal data class OutdatedReport(
    val outdated: OutdatedVersion,
    val reportId: ReportId,
    val visitId: VisitId,
    val siteId: SiteId,
    val number: Int,
    val signedAt: Instant,
)

/** The current lab's signed versions that no longer say what its records say (REQ-REPT-033). */
@Repository
internal class OutdatedVersionRepository(
    private val dsl: DSLContext,
) {
    fun find(version: ReportVersionId): OutdatedVersion? =
        dsl
            .selectFrom(OUTDATED_VERSION)
            .where(OUTDATED_VERSION.VERSION_ID.eq(version.value))
            .fetchOne()
            ?.let(::toOutdated)

    fun insert(outdated: OutdatedVersion) {
        dsl
            .insertInto(OUTDATED_VERSION)
            .set(OUTDATED_VERSION.VERSION_ID, outdated.versionId.value)
            .set(OUTDATED_VERSION.TENANT_ID, TenantContext.current().value)
            .set(OUTDATED_VERSION.PATIENT_DETAILS, OutdatedReason.PATIENT_DETAILS in outdated.reasons)
            .set(OUTDATED_VERSION.EARLIER_RESULTS, OutdatedReason.EARLIER_RESULTS in outdated.reasons)
            .set(OUTDATED_VERSION.REFERENCE_RANGES, OutdatedReason.REFERENCE_RANGES in outdated.reasons)
            .set(OUTDATED_VERSION.FOUND_AT, outdated.foundAt.atUtc())
            .execute()
    }

    /** Stores [outdated], one version on from the row it changes. */
    fun update(outdated: OutdatedVersion) {
        val updated =
            dsl
                .update(OUTDATED_VERSION)
                .set(OUTDATED_VERSION.PATIENT_DETAILS, OutdatedReason.PATIENT_DETAILS in outdated.reasons)
                .set(OUTDATED_VERSION.EARLIER_RESULTS, OutdatedReason.EARLIER_RESULTS in outdated.reasons)
                .set(OUTDATED_VERSION.REFERENCE_RANGES, OutdatedReason.REFERENCE_RANGES in outdated.reasons)
                .set(OUTDATED_VERSION.FOUND_AT, outdated.foundAt.atUtc())
                .set(OUTDATED_VERSION.KEPT_AT, outdated.kept?.at?.atUtc())
                .set(OUTDATED_VERSION.KEPT_BY, outdated.kept?.by?.value)
                .set(OUTDATED_VERSION.KEPT_REASON, outdated.kept?.reason)
                .set(OUTDATED_VERSION.VERSION, outdated.version)
                .where(OUTDATED_VERSION.VERSION_ID.eq(outdated.versionId.value), OUTDATED_VERSION.VERSION.eq(outdated.version - 1))
                .execute()
        check(updated == 1) { "Outdated version ${outdated.versionId} changed while its report was locked" }
    }

    /**
     * The reports at [sites] whose version in force is outdated and waits for a decision, the
     * longest waiting first, at most [limit]. One being amended isn't among them.
     */
    fun waiting(
        sites: Collection<SiteId>,
        limit: Int,
    ): List<OutdatedReport> =
        dsl
            .select(
                OUTDATED_VERSION,
                REPORT.ID,
                REPORT.VISIT_ID,
                REPORT.SITE_ID,
                REPORT_VERSION.NUMBER,
                REPORT_VERSION.SIGNED_AT,
            ).from(OUTDATED_VERSION)
            .join(REPORT_VERSION)
            .on(REPORT_VERSION.ID.eq(OUTDATED_VERSION.VERSION_ID))
            .join(REPORT)
            .on(REPORT.ID.eq(REPORT_VERSION.REPORT_ID))
            .where(
                REPORT.SITE_ID.`in`(sites.map { it.value }),
                REPORT.AMENDS.isNull,
                REPORT_VERSION.STATUS.eq(ReportVersionStatus.AUTHORISED.code),
                OUTDATED_VERSION.KEPT_AT.isNull,
                OUTDATED_VERSION.PATIENT_DETAILS.isTrue
                    .or(OUTDATED_VERSION.EARLIER_RESULTS.isTrue)
                    .or(OUTDATED_VERSION.REFERENCE_RANGES.isTrue),
            ).orderBy(OUTDATED_VERSION.FOUND_AT, OUTDATED_VERSION.VERSION_ID)
            .limit(limit)
            .fetch {
                OutdatedReport(
                    toOutdated(it.value1()),
                    ReportId(it[REPORT.ID]),
                    VisitId(it[REPORT.VISIT_ID]),
                    SiteId(it[REPORT.SITE_ID]),
                    it[REPORT_VERSION.NUMBER],
                    it[REPORT_VERSION.SIGNED_AT].toInstant(),
                )
            }

    private fun toOutdated(record: OutdatedVersionRecord): OutdatedVersion =
        OutdatedVersion(
            versionId = ReportVersionId(record.versionId),
            reasons =
                buildSet {
                    if (record.patientDetails) add(OutdatedReason.PATIENT_DETAILS)
                    if (record.earlierResults) add(OutdatedReason.EARLIER_RESULTS)
                    if (record.referenceRanges) add(OutdatedReason.REFERENCE_RANGES)
                },
            foundAt = record.foundAt.toInstant(),
            version = record.version,
            kept =
                record.keptAt?.let {
                    OutdatedVersion.Kept(checkNotNull(record.keptReason), it.toInstant(), UserId(checkNotNull(record.keptBy)))
                },
        )
}
