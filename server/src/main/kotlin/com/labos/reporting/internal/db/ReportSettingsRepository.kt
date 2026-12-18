package com.labos.reporting.internal.db

import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.reporting.internal.db.jooq.Tables.REPORT_SETTINGS
import com.labos.reporting.internal.domain.DepartmentLayout
import com.labos.reporting.internal.domain.Letterhead
import com.labos.reporting.internal.domain.ReportSettings
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant

/** The current lab's report settings (ADR-075). */
@Repository
internal class ReportSettingsRepository(
    private val dsl: DSLContext,
) {
    /** The lab's settings, or the defaults when it has never changed them. */
    fun current(): ReportSettings =
        dsl
            .selectFrom(REPORT_SETTINGS)
            .fetchOne()
            ?.let { record ->
                ReportSettings(
                    earlierResults = record.earlierResults,
                    version = record.version,
                    letterhead =
                        record.letterheadTopMm?.let { top -> Letterhead(top, checkNotNull(record.letterheadBottomMm)) },
                    departments = DepartmentLayout.fromCode(record.departments),
                )
            }
            ?: ReportSettings.DEFAULT

    /** Keeps [settings] if the lab's are still at [expectedVersion]; whether they were. */
    fun save(
        settings: ReportSettings,
        expectedVersion: Int,
        at: Instant,
        by: UserId,
    ): Boolean =
        if (expectedVersion == 0) {
            dsl
                .insertInto(REPORT_SETTINGS)
                .set(REPORT_SETTINGS.TENANT_ID, TenantContext.current().value)
                .set(REPORT_SETTINGS.EARLIER_RESULTS, settings.earlierResults)
                .set(REPORT_SETTINGS.LETTERHEAD_TOP_MM, settings.letterhead?.topMm)
                .set(REPORT_SETTINGS.LETTERHEAD_BOTTOM_MM, settings.letterhead?.bottomMm)
                .set(REPORT_SETTINGS.DEPARTMENTS, settings.departments.code)
                .set(REPORT_SETTINGS.UPDATED_AT, at.atUtc())
                .set(REPORT_SETTINGS.UPDATED_BY, by.value)
                .set(REPORT_SETTINGS.VERSION, 1)
                .onConflict(REPORT_SETTINGS.TENANT_ID)
                .doNothing()
                .execute() == 1
        } else {
            dsl
                .update(REPORT_SETTINGS)
                .set(REPORT_SETTINGS.EARLIER_RESULTS, settings.earlierResults)
                .set(REPORT_SETTINGS.LETTERHEAD_TOP_MM, settings.letterhead?.topMm)
                .set(REPORT_SETTINGS.LETTERHEAD_BOTTOM_MM, settings.letterhead?.bottomMm)
                .set(REPORT_SETTINGS.DEPARTMENTS, settings.departments.code)
                .set(REPORT_SETTINGS.UPDATED_AT, at.atUtc())
                .set(REPORT_SETTINGS.UPDATED_BY, by.value)
                .set(REPORT_SETTINGS.VERSION, expectedVersion + 1)
                .where(REPORT_SETTINGS.VERSION.eq(expectedVersion))
                .execute() == 1
        }
}
