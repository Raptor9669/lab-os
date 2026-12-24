package com.labos.reporting.internal.app

import com.labos.catalog.Tests
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.integration.MessageNames
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.orders.Visits
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FileStore
import com.labos.platform.Ids
import com.labos.platform.OneTimeCode
import com.labos.platform.PatientLinkKind
import com.labos.platform.PatientLinkToken
import com.labos.platform.PermissionDenied
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.DeliveryCodeRepository
import com.labos.reporting.internal.db.DeliveryRepository
import com.labos.reporting.internal.db.DeliverySettingsRepository
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.domain.CodeOutcome
import com.labos.reporting.internal.domain.Delivery
import com.labos.reporting.internal.domain.DeliveryCode
import com.labos.reporting.internal.domain.LinkCheck
import com.labos.reporting.internal.domain.LinkCodeSpent
import com.labos.reporting.internal.domain.Openings
import com.labos.reporting.internal.domain.PatientResults
import com.labos.reporting.internal.domain.ReportLinkBeingCorrected
import com.labos.reporting.internal.domain.ReportLinkLocked
import com.labos.reporting.internal.domain.ReportLinkNotOpened
import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.domain.ReportVersion
import com.labos.reporting.internal.domain.ReportVersionStatus
import com.labos.reporting.internal.domain.TooManyLinkCodes
import com.labos.reporting.internal.domain.WrongBirthDate
import com.labos.reporting.internal.domain.WrongLinkCode
import com.labos.reporting.internal.domain.sha256
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Report links, at `/d/<token>` (ADR-050). A link lets its patient in until it expires, however
 * often it is opened, and only after they pass its check.
 */
@Service
internal class ReportLinks(
    private val deliveries: DeliveryRepository,
    private val clock: Clock,
) : PatientLinkKind {
    override val prefix: String = PREFIX

    @Transactional(readOnly = true)
    override fun patientFor(token: PatientLinkToken): UUID? =
        deliveries.findByToken(token.hash)?.takeIf { it.opensAt(clock.instant()) }?.patientId?.value

    companion object {
        const val PREFIX = "d"
    }
}

/** What the link's page shows before and after its check. */
internal data class LinkPage(
    val delivery: Delivery,
    /** The report's current version, which may be an amendment of the one the link was sent for (ADR-073). */
    val version: ReportVersion,
    /**
     * Whether the lab is correcting the report (ADR-073): the version in force is known to be
     * wrong, so the page shows and gives nothing of it until the corrected one is signed.
     */
    val beingCorrected: Boolean,
    /** How the patient proves the link is theirs. */
    val check: LinkCheck,
    val locked: Boolean,
    /** The code the patient was sent, while it can still open the link, if the page names it. */
    val code: DeliveryCode?,
    /** The results the version prints, once the link is open, when the lab shows them on the page (ADR-158). */
    val results: PatientResults? = null,
)

/** A link its patient passed the check of: the page, and the opening the page's forms carry. */
internal data class OpenedLink(
    val page: LinkPage,
    val opening: String,
)

/**
 * The patient opens their report from the link (REQ-REPT-013, implementation guide §10.6): their
 * date of birth, or a code sent to the number the link went to when the record has only an age,
 * opens the page for a few minutes; five wrong tries in a row lock the link for an hour. Each step
 * runs as the patient the link names, on their delivery only. Every opening and download is audited.
 */
@Service
internal class OpenReportLink(
    private val policy: Policy,
    private val deliveries: DeliveryRepository,
    private val codes: DeliveryCodeRepository,
    private val versions: ReportVersionRepository,
    private val reports: ReportRepository,
    private val settings: DeliverySettingsRepository,
    private val visits: Visits,
    private val tests: Tests,
    private val mapper: JsonMapper,
    private val patients: Patients,
    private val messaging: Messaging,
    private val files: FileStore,
    private val auditLog: AuditLog,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    /** The page for [token], with the code [codeId] the patient was sent, if any. */
    @Transactional(readOnly = true)
    fun open(
        token: PatientLinkToken,
        codeId: UUID?,
    ): LinkPage {
        policy.require(ReportingPermissions.OPEN_LINK, Purpose.CARE)
        val delivery = deliveryFor(token)
        val now = clock.nowMicros()
        val code = codeId?.let { codes.find(delivery.id, it) }?.takeIf { it.usableAt(now) }
        return page(delivery, code, now)
    }

    /** Sends a code to the number and by the channel the link went to, in [language], for a record with only an age. */
    @Transactional
    fun sendCode(
        token: PatientLinkToken,
        language: String,
    ): DeliveryCode {
        policy.require(ReportingPermissions.OPEN_LINK, Purpose.CARE)
        val delivery = deliveryFor(token, lock = true)
        val now = clock.nowMicros()
        if (checkFor(delivery) != LinkCheck.CODE) throw PermissionDenied(ReportingPermissions.OPEN_LINK)
        if (delivery.lockedAt(now)) throw ReportLinkLocked()
        if (codes.countSentSince(delivery.id, now - CODE_WINDOW) >= MAX_CODES) throw TooManyLinkCodes()
        val version = checkNotNull(versions.find(delivery.versionId)) { "A delivery's version is kept" }
        val id = Ids.new()
        val code = OneTimeCode.generate()
        val message =
            messaging.send(
                OutboundMessage(
                    channel = delivery.channel,
                    recipient = delivery.recipient,
                    template = if (delivery.toDoctor) DOCTOR_CODE_TEMPLATE else CODE_TEMPLATE,
                    language = language.takeIf { it in DeliverReports.LANGUAGES } ?: delivery.language,
                    parameters =
                        mapOf(
                            "code" to code,
                            "labName" to MessageNames.labName(version.summary.labName),
                            "minutes" to OneTimeCode.VALIDITY.toMinutes().toString(),
                        ),
                    sensitive = true,
                ),
            )
        val sent = DeliveryCode(id, delivery.id, OneTimeCode.hash(id, code), message, now, now + OneTimeCode.VALIDITY, 0, null)
        codes.insert(sent)
        audit("reporting.report-link.code-sent", delivery, mapOf("messageId" to message.value))
        return sent
    }

    /**
     * Opens the link with the patient's [birthDate]. A wrong one counts against the link, in this
     * transaction, which commits even as the request fails.
     */
    @Transactional(noRollbackFor = [WrongBirthDate::class, ReportLinkLocked::class])
    fun checkBirthDate(
        token: PatientLinkToken,
        birthDate: LocalDate,
    ): OpenedLink {
        policy.require(ReportingPermissions.OPEN_LINK, Purpose.CARE)
        val delivery = deliveryFor(token, lock = true)
        val now = clock.nowMicros()
        if (delivery.lockedAt(now)) throw ReportLinkLocked()
        if (checkFor(delivery) != LinkCheck.BIRTH_DATE) throw PermissionDenied(ReportingPermissions.OPEN_LINK)
        val demographics = patients.demographics(delivery.patientId) ?: throw ResourceNotFound("patient")
        if (demographics.birthDate != birthDate) failed(delivery, now) { WrongBirthDate() }
        return opened(delivery, now, LinkCheck.BIRTH_DATE)
    }

    /** Opens the link with the [code] sent as [codeId]. A wrong one counts against the code and the link, as [checkBirthDate]. */
    @Transactional(noRollbackFor = [WrongLinkCode::class, ReportLinkLocked::class, LinkCodeSpent::class])
    fun checkCode(
        token: PatientLinkToken,
        codeId: UUID,
        code: String,
    ): OpenedLink {
        policy.require(ReportingPermissions.OPEN_LINK, Purpose.CARE)
        val delivery = deliveryFor(token, lock = true)
        val now = clock.nowMicros()
        if (delivery.lockedAt(now)) throw ReportLinkLocked()
        val sent = codes.findForUpdate(delivery.id, codeId) ?: throw LinkCodeSpent()
        when (sent.attempt(code, now)) {
            CodeOutcome.RIGHT -> {
                codes.markVerified(sent.id, now)
            }

            CodeOutcome.WRONG -> {
                codes.recordFailedAttempt(sent.id)
                failed(delivery, now) { WrongLinkCode() }
            }

            CodeOutcome.EXPIRED, CodeOutcome.LOCKED, CodeOutcome.USED -> {
                throw LinkCodeSpent()
            }
        }
        return opened(delivery, now, LinkCheck.CODE)
    }

    /** The page again, while [opening] lets the patient in. */
    @Transactional(readOnly = true)
    fun report(
        token: PatientLinkToken,
        opening: String,
    ): LinkPage {
        policy.require(ReportingPermissions.OPEN_LINK, Purpose.CARE)
        val delivery = deliveryFor(token)
        val now = clock.nowMicros()
        if (!delivery.openedBy(opening, now)) throw ReportLinkNotOpened()
        return openedPage(delivery, now)
    }

    /**
     * The signed PDF, exactly as kept, while [opening] lets the patient in; never while the lab is
     * correcting the report. The file is read after the transaction ends.
     */
    fun pdf(
        token: PatientLinkToken,
        opening: String,
    ): ByteArray {
        policy.require(ReportingPermissions.OPEN_LINK, Purpose.CARE)
        val version =
            checkNotNull(
                transactions.execute {
                    val delivery = deliveryFor(token)
                    if (!delivery.openedBy(opening, clock.nowMicros())) throw ReportLinkNotOpened()
                    if (beingCorrected(delivery)) throw ReportLinkBeingCorrected()
                    audit("reporting.report-link.downloaded", delivery)
                    currentVersion(delivery)
                },
            )
        val pdf = files.read(version.file)
        check(MessageDigest.isEqual(sha256(pdf), version.sha256)) { "Signed version ${version.id} no longer matches its hash" }
        return pdf
    }

    /** [delivery]'s page once its patient has passed the check, with the results when the lab shows them. */
    private fun openedPage(
        delivery: Delivery,
        now: Instant,
    ): LinkPage = page(delivery, null, now).let { it.copy(results = resultsOn(it)) }

    /**
     * What the version on [page] prints, for its patient to read there (ADR-158): not on the doctor's copy,
     * of a report with a sensitive test, or while the lab is correcting it. A version signed before what
     * it printed was kept has only its PDF.
     */
    private fun resultsOn(page: LinkPage): PatientResults? {
        if (page.delivery.toDoctor || page.beingCorrected || !settings.current().resultsOnPage) return null
        val report = reports.find(page.delivery.reportId) ?: return null
        val visit = visits.find(report.visitId) ?: return null
        if (tests.versions(visit.items.map { it.testVersionId }.toSet()).values.any { it.sensitive }) return null
        return versions.modelOf(page.version.id)?.let { PatientResults.of(mapper.readValue(it, ReportModel::class.java)) }
    }

    private fun page(
        delivery: Delivery,
        code: DeliveryCode?,
        now: Instant,
    ): LinkPage =
        LinkPage(
            delivery = delivery,
            version = currentVersion(delivery),
            beingCorrected = beingCorrected(delivery),
            check = checkFor(delivery),
            locked = delivery.lockedAt(now),
            code = code,
        )

    /**
     * The version [delivery]'s link opens: the report's current one, so a patient whose report was
     * amended since never reads the version it replaced (ADR-073).
     */
    private fun currentVersion(delivery: Delivery): ReportVersion =
        versions.ofReport(delivery.reportId).lastOrNull { it.status == ReportVersionStatus.AUTHORISED }
            ?: checkNotNull(versions.find(delivery.versionId)) { "A delivery's version is kept" }

    /** Whether a signatory has reopened [delivery]'s signed report to amend it, and its new version isn't signed yet. */
    private fun beingCorrected(delivery: Delivery): Boolean = reports.find(delivery.reportId)?.amendment != null

    /** Counts a wrong try against [delivery], and throws the lock once there have been five, else what [wrong] makes. */
    private fun failed(
        delivery: Delivery,
        now: Instant,
        wrong: () -> RuntimeException,
    ): Nothing {
        val failure = delivery.failedCheck(now)
        deliveries.recordFailedCheck(delivery.id, failure)
        audit("reporting.report-link.check-failed", delivery, mapOf("locked" to (failure.lockedUntil != null)))
        throw if (failure.lockedUntil != null) ReportLinkLocked() else wrong()
    }

    private fun opened(
        delivery: Delivery,
        now: Instant,
        check: LinkCheck,
    ): OpenedLink {
        val opening = Openings.issue()
        deliveries.open(delivery.id, Delivery.Opening(Openings.hash(opening), now + Openings.LIFETIME), now)
        audit("reporting.report-link.opened", delivery, mapOf("check" to check.code))
        val reopened = checkNotNull(deliveries.find(delivery.id)) { "The delivery was just opened" }
        return OpenedLink(openedPage(reopened, now), opening)
    }

    /** How [delivery]'s link opens: the doctor's copy by a code sent to the doctor (ADR-080), else as its patient's record allows. */
    private fun checkFor(delivery: Delivery): LinkCheck {
        if (delivery.toDoctor) return LinkCheck.CODE
        val demographics = patients.demographics(delivery.patientId) ?: throw ResourceNotFound("patient")
        return if (demographics.birthDateApproximate) LinkCheck.CODE else LinkCheck.BIRTH_DATE
    }

    private fun audit(
        action: String,
        delivery: Delivery,
        detail: Map<String, Any> = emptyMap(),
    ) {
        auditLog.record(
            AuditEntry(
                action,
                LINK_ENTITY,
                delivery.id,
                Purpose.CARE,
                mapOf("report" to delivery.reportId.value, "version" to delivery.versionId.value) + detail,
            ),
        )
    }

    /** The delivery [token] belongs to, when it is the current patient's and still opens: the link fixes whose report this is. */
    private fun deliveryFor(
        token: PatientLinkToken,
        lock: Boolean = false,
    ): Delivery {
        val patient = ActorContext.current().patientId?.let(::PatientId)
        return deliveries
            .findByToken(token.hash, lock)
            ?.takeIf { it.patientId == patient && it.opensAt(clock.nowMicros()) }
            ?: throw PermissionDenied(ReportingPermissions.OPEN_LINK)
    }

    private companion object {
        const val LINK_ENTITY = "reporting.report-link"
        const val CODE_TEMPLATE = "reporting.report-code"

        /** The code that opens the doctor's copy, sent to the doctor (ADR-080). */
        const val DOCTOR_CODE_TEMPLATE = "reporting.doctor-report-code"
        const val MAX_CODES = 5
        val CODE_WINDOW: Duration = Duration.ofHours(1)
    }
}
