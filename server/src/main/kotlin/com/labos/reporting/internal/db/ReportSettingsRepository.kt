package com.labos.reporting.internal.db

import com.labos.platform.StoredFile
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.reporting.internal.db.jooq.Tables.REPORT_SETTINGS
import com.labos.reporting.internal.domain.DepartmentLayout
import com.labos.reporting.internal.domain.Letterhead
import com.labos.reporting.internal.domain.PageSide
import com.labos.reporting.internal.domain.ReportAppearance
import com.labos.reporting.internal.domain.ReportLogo
import com.labos.reporting.internal.domain.ReportSettings
import com.labos.reporting.internal.domain.Typeface
import org.jooq.DSLContext
import org.jooq.Field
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
                    appearance =
                        ReportAppearance(
                            logo = record.logoFile?.let { ReportLogo(StoredFile(it), checkNotNull(record.logoSha256)) },
                            typeface = Typeface.fromCode(record.typeface),
                            signatureSide = PageSide.fromCode(record.signatureSide),
                            symbolSide = PageSide.fromCode(record.symbolSide),
                            footer = record.footer,
                        ),
                )
            }
            ?: ReportSettings.DEFAULT

    /** Keeps [settings] if the lab's are still at [expectedVersion]; whether they were. */
    fun save(
        settings: ReportSettings,
        expectedVersion: Int,
        at: Instant,
        by: UserId,
    ): Boolean {
        val values = valuesOf(settings) + mapOf(REPORT_SETTINGS.UPDATED_AT to at.atUtc(), REPORT_SETTINGS.UPDATED_BY to by.value)
        return if (expectedVersion == 0) {
            dsl
                .insertInto(REPORT_SETTINGS)
                .set(REPORT_SETTINGS.TENANT_ID, TenantContext.current().value)
                .set(values)
                .set(REPORT_SETTINGS.VERSION, 1)
                .onConflict(REPORT_SETTINGS.TENANT_ID)
                .doNothing()
                .execute() == 1
        } else {
            dsl
                .update(REPORT_SETTINGS)
                .set(values)
                .set(REPORT_SETTINGS.VERSION, expectedVersion + 1)
                .where(REPORT_SETTINGS.VERSION.eq(expectedVersion))
                .execute() == 1
        }
    }

    private fun valuesOf(settings: ReportSettings): Map<Field<*>, Any?> =
        mapOf(
            REPORT_SETTINGS.EARLIER_RESULTS to settings.earlierResults,
            REPORT_SETTINGS.LETTERHEAD_TOP_MM to settings.letterhead?.topMm,
            REPORT_SETTINGS.LETTERHEAD_BOTTOM_MM to settings.letterhead?.bottomMm,
            REPORT_SETTINGS.DEPARTMENTS to settings.departments.code,
            REPORT_SETTINGS.LOGO_FILE to settings.appearance.logo?.file?.key,
            REPORT_SETTINGS.LOGO_SHA256 to settings.appearance.logo?.sha256,
            REPORT_SETTINGS.TYPEFACE to settings.appearance.typeface.code,
            REPORT_SETTINGS.SIGNATURE_SIDE to settings.appearance.signatureSide.code,
            REPORT_SETTINGS.SYMBOL_SIDE to settings.appearance.symbolSide.code,
            REPORT_SETTINGS.FOOTER to settings.appearance.footer,
        )
}
