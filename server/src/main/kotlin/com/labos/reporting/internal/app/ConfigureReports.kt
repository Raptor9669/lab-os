package com.labos.reporting.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.FileKind
import com.labos.platform.FileStore
import com.labos.platform.PngImage
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.RetentionSchedule
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportSettingsRepository
import com.labos.reporting.internal.domain.DepartmentLayout
import com.labos.reporting.internal.domain.InvalidReportSettings
import com.labos.reporting.internal.domain.Letterhead
import com.labos.reporting.internal.domain.PageSide
import com.labos.reporting.internal.domain.ReportAppearance
import com.labos.reporting.internal.domain.ReportLogo
import com.labos.reporting.internal.domain.ReportSettings
import com.labos.reporting.internal.domain.Typeface
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.time.Clock
import java.time.ZoneOffset
import java.util.HexFormat

/**
 * The lab admin sets how the lab's reports print and look (implementation guide §10.2). A change
 * applies to reports rendered from then on: a signed version keeps what it printed.
 */
@Service
internal class ConfigureReports(
    private val policy: Policy,
    private val settings: ReportSettingsRepository,
    private val files: FileStore,
    private val retention: RetentionSchedule,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** The lab's report settings. */
    @Transactional(readOnly = true)
    fun settings(): ReportSettings {
        policy.require(ReportingPermissions.CONFIGURE_REPORTS, Purpose.CARE)
        return settings.current()
    }

    /** Changes the lab's report settings to [form], if they are still at [expectedVersion]; its logo stays. */
    @Transactional
    fun change(
        expectedVersion: Int,
        form: ReportSettingsForm,
    ): ReportSettings {
        policy.require(ReportingPermissions.CONFIGURE_REPORTS, Purpose.CARE)
        val footer = form.footer?.trim()?.takeIf(String::isNotEmpty)
        check(form, footer)
        val changed =
            ReportSettings(
                earlierResults = form.earlierResults,
                version = expectedVersion + 1,
                letterhead = form.letterhead?.let { Letterhead(it.topMm, it.bottomMm) },
                departments = form.departments,
                appearance =
                    ReportAppearance(at(expectedVersion).appearance.logo, form.typeface, form.signatureSide, form.symbolSide, footer),
            )
        return save(
            changed,
            "reporting.report-settings.changed",
            listOfNotNull(
                "earlierResults" to form.earlierResults,
                "departments" to form.departments.code,
                form.letterhead?.let { "letterheadTopMm" to it.topMm },
                form.letterhead?.let { "letterheadBottomMm" to it.bottomMm },
                "typeface" to form.typeface.code,
                "signatureSide" to form.signatureSide.code,
                "symbolSide" to form.symbolSide.code,
                "footer" to (footer != null),
            ).toMap(),
        )
    }

    /**
     * Makes [content] the logo the lab's reports print (ADR-155), if the settings are still at [expectedVersion]:
     * a PNG within [PngImage]'s limits. It is kept as long as the reports that print it, even once replaced,
     * so a copy of an old report still shows the logo of its day.
     */
    @Transactional
    fun uploadLogo(
        expectedVersion: Int,
        content: ByteArray,
    ): ReportSettings {
        policy.require(ReportingPermissions.CONFIGURE_REPORTS, Purpose.CARE)
        PngImage.problem("logo", content)?.let { throw InvalidReportSettings(listOf(it)) }
        val current = at(expectedVersion)
        val sha256 = MessageDigest.getInstance("SHA-256").digest(content)
        val retainUntil = clock.nowMicros().atOffset(ZoneOffset.UTC).plus(retention.keptFor(RETENTION_KEY)).toInstant()
        val file = files.store(LOGOS, "${HexFormat.of().formatHex(sha256)}.png", content, retainUntil)
        return save(current.withLogo(ReportLogo(file, sha256)), "reporting.report-settings.logo-uploaded", mapOf("bytes" to content.size))
    }

    /** Takes the logo off the lab's reports, if the settings are still at [expectedVersion]. */
    @Transactional
    fun removeLogo(expectedVersion: Int): ReportSettings {
        policy.require(ReportingPermissions.CONFIGURE_REPORTS, Purpose.CARE)
        val current = at(expectedVersion)
        if (current.appearance.logo == null) return current
        return save(current.withLogo(null), "reporting.report-settings.logo-removed", emptyMap())
    }

    private fun check(
        form: ReportSettingsForm,
        footer: String?,
    ) {
        val errors =
            buildList {
                if (form.earlierResults !in ReportSettings.EARLIER_RESULTS) add(FieldError("earlierResults", "OutOfRange"))
                form.letterhead?.let {
                    if (it.topMm !in Letterhead.TOP_MM) add(FieldError("letterhead.topMm", "OutOfRange"))
                    if (it.bottomMm !in Letterhead.BOTTOM_MM) add(FieldError("letterhead.bottomMm", "OutOfRange"))
                }
                if (footer != null && !ReportAppearance.isFooter(footer)) add(FieldError("appearance.footer", "Size"))
            }
        if (errors.isNotEmpty()) throw InvalidReportSettings(errors)
    }

    /** The lab's settings, seen at [version]. */
    private fun at(version: Int): ReportSettings = settings.current().also { if (it.version != version) throw StaleVersion() }

    private fun ReportSettings.withLogo(logo: ReportLogo?): ReportSettings =
        copy(version = version + 1, appearance = appearance.copy(logo = logo))

    /** Keeps [changed] over the version before it, and audits it as [action]. */
    private fun save(
        changed: ReportSettings,
        action: String,
        detail: Map<String, Any?>,
    ): ReportSettings {
        val user = checkNotNull(ActorContext.current().userId) { "Staff change the settings" }
        if (!settings.save(changed, changed.version - 1, clock.nowMicros(), user)) throw StaleVersion()
        auditLog.record(AuditEntry(action, "reporting.report-settings", TenantContext.current().value, Purpose.CARE, detail))
        return changed
    }

    private companion object {
        /** The logo prints on reports, so it is kept as long as they are (ADR-058). */
        const val RETENTION_KEY = "reports"
        val LOGOS = FileKind("report-logos")
    }
}

/** The settings asked for, before they are checked: every one but the logo, which is uploaded on its own. */
internal data class ReportSettingsForm(
    val earlierResults: Int,
    val letterhead: LetterheadMargins? = null,
    val departments: DepartmentLayout = DepartmentLayout.TOGETHER,
    val typeface: Typeface = Typeface.SANS,
    val signatureSide: PageSide = PageSide.LEFT,
    val symbolSide: PageSide = PageSide.RIGHT,
    val footer: String? = null,
)

/** The room asked for a letterhead, before it is checked (ADR-077). */
internal data class LetterheadMargins(
    val topMm: Int,
    val bottomMm: Int,
)
