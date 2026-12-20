package com.labos.reporting.internal.app

import com.labos.billing.events.PaymentReceived
import com.labos.catalog.TestVersionId
import com.labos.catalog.Tests
import com.labos.consent.ConsentPurposes
import com.labos.consent.Consents
import com.labos.identity.PatientId
import com.labos.identity.PatientMobile
import com.labos.identity.Patients
import com.labos.identity.PractitionerId
import com.labos.identity.Practitioners
import com.labos.identity.ReferringPractitioner
import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.integration.MessageNames
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.integration.events.MessageFailed
import com.labos.integration.events.MessageSent
import com.labos.orders.OrderItems
import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.PatientLinkToken
import com.labos.platform.PatientPages
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaffNames
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.TenantEventListener
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.reporting.ReportVersionId
import com.labos.reporting.events.ReportAuthorised
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.DeliveryRepository
import com.labos.reporting.internal.db.DeliverySettingsRepository
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.db.ReportSettingsRepository
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.domain.Delivery
import com.labos.reporting.internal.domain.DeliveryMobileNotOnRecord
import com.labos.reporting.internal.domain.DeliverySettings
import com.labos.reporting.internal.domain.DeliveryStatus
import com.labos.reporting.internal.domain.InvalidDelivery
import com.labos.reporting.internal.domain.InvalidDeliverySettings
import com.labos.reporting.internal.domain.NoChannelConsent
import com.labos.reporting.internal.domain.NoEmailOnRecord
import com.labos.reporting.internal.domain.NoReferringDoctor
import com.labos.reporting.internal.domain.ReferringDoctorHasNoMobile
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportHeldForDues
import com.labos.reporting.internal.domain.ReportStatus
import com.labos.reporting.internal.domain.ReportVersion
import com.labos.reporting.internal.domain.SensitiveReportToDoctor
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * What the desk asks for: the version's link by [channel] in [language], to the number at
 * [mobileIndex] of the patient's record by WhatsApp or SMS, or by email to their own address.
 */
internal data class DeliveryRequest(
    val channel: MessageChannel,
    val mobileIndex: Int?,
    val language: String,
)

/** A visit's referring doctor, with the number the doctor's copy goes to, if the lab has one (ADR-080). */
internal data class Referrer(
    val doctor: ReferringPractitioner,
    val mobile: String?,
)

/** A delivery the desk asked for, with its version's number and the sender's name. */
internal data class DeliverySent(
    val delivery: Delivery,
    val versionNumber: Int,
    val sentBy: String?,
)

/** A report's deliveries, and what the desk may send it by now; empty while the visit has no report. */
internal data class DeliveryOptions(
    /** The visit's report; null until it has one, or when the staff member can't see its site. */
    val report: Report?,
    /** The visit's patient; null until the visit has a report. */
    val patient: PatientId?,
    /** Whether a test of the visit is sensitive, so its report never goes out on its own (plan §3.5). */
    val sensitive: Boolean,
    /** The numbers on the patient's record, in its order; staff see their last four digits only. */
    val mobiles: List<PatientMobile>,
    /** The patient's own email address, which staff see in part (ADR-081); null when the record has none. */
    val email: String?,
    /** The channels the patient has agreed to receive reports by, now. */
    val channels: List<MessageChannel>,
    /** The language the patient read the notice in, to send in unless the desk chooses another. */
    val language: String,
    /** What holds the report while the lab holds reports for dues (ADR-072); null when nothing does. */
    val heldForDues: DuesHold?,
    /** Whether a signatory is amending the signed report, so nothing is sent until its new version is signed (ADR-073). */
    val beingAmended: Boolean,
    /** Whether the signed version in force is an interim, its other tests still to come (ADR-076). */
    val interim: Boolean,
    /** Whether the signed version in force replaced one that went to someone, and has itself gone to no one (REQ-REPT-030). */
    val versionUnsent: Boolean,
    /** The visit's referring doctor, for the doctor's copy (ADR-080); null when the patient came on their own. */
    val referrer: Referrer?,
    /** Whether the lab gave its letterhead, so a print may be on it (ADR-077, ADR-082). */
    val letterhead: Boolean,
    val deliveries: List<Delivery>,
    /** The number of each version [deliveries] sent. */
    val versionNumbers: Map<ReportVersionId, Int>,
    /** The names of the staff who sent [deliveries]. */
    val senders: Map<UserId, String>,
)

/**
 * Sends a signed report's link to the patient (REQ-REPT-012, implementation guide §10.6, §12.2,
 * ADR-050): never the PDF, only a link of its own, behind a check of the patient's date of birth or a
 * code. It goes by WhatsApp or SMS to a number on their record, or by email to their own address
 * (ADR-081), each only if the patient agreed to reports that way. Once a report is signed it goes out
 * on its own, unless the lab turned that off or a test is sensitive; the desk can send it again, by
 * another channel or to another number.
 */
@Service
internal class DeliverReports(
    private val policy: Policy,
    private val reports: ReportRepository,
    private val versions: ReportVersionRepository,
    private val deliveries: DeliveryRepository,
    private val settings: DeliverySettingsRepository,
    private val reportSettings: ReportSettingsRepository,
    private val visits: Visits,
    private val tests: Tests,
    private val patients: Patients,
    private val practitioners: Practitioners,
    private val consents: Consents,
    private val messaging: Messaging,
    private val pages: PatientPages,
    private val links: ReportLinks,
    private val staffNames: StaffNames,
    private val releases: ReleaseChecks,
    private val orderItems: OrderItems,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /**
     * The deliveries of [visitId]'s report, with the numbers and channels the desk may send it by, or
     * none while the visit has no report the staff member can see: the visit's screen asks before
     * any report exists, and that is no error.
     */
    @Transactional(readOnly = true)
    fun options(visitId: VisitId): DeliveryOptions {
        policy.require(ReportingPermissions.DELIVER, Purpose.CARE)
        val report = visible(visitId) ?: return noReport()
        val visit = visits.find(report.visitId) ?: throw ResourceNotFound("report")
        val patient = visit.patientId
        val found = deliveries.ofReport(report.id)
        return DeliveryOptions(
            report = report,
            patient = patient,
            sensitive = sensitive(visit.items.map { it.testVersionId }),
            mobiles = patients.mobiles(patient).orEmpty(),
            email = patients.email(patient),
            channels = consentedChannels(patient),
            language = languageOf(patient),
            heldForDues = heldFor(report.visitId),
            beingAmended = report.amendment != null,
            interim = report.interimVersion != null,
            versionUnsent = deliveries.hasUnsentVersion(report.id),
            referrer = visit.referringDoctor?.let { Referrer(it, practitioners.mobile(it.id)) },
            letterhead = reportSettings.current().letterhead != null,
            deliveries = found,
            versionNumbers = versions.ofReport(report.id).associate { it.id to it.number },
            senders = staffNames.of(found.mapNotNull { it.requestedBy }.toSet()),
        )
    }

    /**
     * Sends the current version of [visitId]'s report as [request] asks (REQ-REPT-012); a sensitive
     * report too, since the desk chose to.
     */
    @Transactional
    fun send(
        visitId: VisitId,
        request: DeliveryRequest,
    ): DeliverySent {
        policy.require(ReportingPermissions.DELIVER, Purpose.CARE)
        if (request.language !in LANGUAGES) throw InvalidDelivery(listOf(FieldError("language", "Unknown")))
        val report = seen(visitId)
        val version = signedVersion(report)
        if (heldFor(report.visitId) != null) throw ReportHeldForDues()
        val patient = visits.find(report.visitId)?.patientId ?: throw ResourceNotFound("report")
        val recipient = askedFor(patient, request)
        val requester = checkNotNull(ActorContext.current().userId) { "Staff send reports" }
        val delivery = checkNotNull(issue(report, version, patient, recipient, requester))
        return DeliverySent(delivery, version.number, staffNames.of(setOf(requester))[requester])
    }

    /**
     * Sends the current version of [visitId]'s report to the visit's referring doctor, by [channel] in
     * [language], at the desk's asking (ADR-080): to the number the lab has for the doctor, opened with
     * a code sent to it. Never a sensitive report's: its release is the patient's own.
     */
    @Transactional
    fun sendToDoctor(
        visitId: VisitId,
        channel: MessageChannel,
        language: String,
    ): DeliverySent {
        policy.require(ReportingPermissions.DELIVER, Purpose.CARE)
        if (language !in LANGUAGES) throw InvalidDelivery(listOf(FieldError("language", "Unknown")))
        val report = seen(visitId)
        val version = signedVersion(report)
        if (heldFor(report.visitId) != null) throw ReportHeldForDues()
        val visit = visits.find(report.visitId) ?: throw ResourceNotFound("report")
        val requester = checkNotNull(ActorContext.current().userId) { "Staff send reports" }
        val delivery = checkNotNull(issue(report, version, visit.patientId, doctorOf(visit, channel, language), requester))
        return DeliverySent(delivery, version.number, staffNames.of(setOf(requester))[requester])
    }

    /** [visit]'s referring doctor, at the number the lab has for them, if its report may go to them. */
    private fun doctorOf(
        visit: VisitSummary,
        channel: MessageChannel,
        language: String,
    ): Recipient {
        if (channel == MessageChannel.EMAIL) throw InvalidDelivery(listOf(FieldError("channel", "Unsupported")))
        if (sensitive(visit.items.map { it.testVersionId })) throw SensitiveReportToDoctor()
        val doctor = visit.referringDoctor ?: throw NoReferringDoctor()
        val mobile = practitioners.mobile(doctor.id) ?: throw ReferringDoctorHasNoMobile()
        return Recipient(channel, mobile, REFERRING_DOCTOR, language, doctor.id)
    }

    /** [report]'s current signed version, which is the one a patient gets. */
    private fun signedVersion(report: Report): ReportVersion = releases.signedVersion(report)

    /** Who [request] sends to, by a channel [patient] agreed to: a number on their record, or their own email address. */
    private fun askedFor(
        patient: PatientId,
        request: DeliveryRequest,
    ): Recipient {
        if (request.channel != MessageChannel.EMAIL && request.mobileIndex == null) {
            throw InvalidDelivery(listOf(FieldError("mobile", "Required")))
        }
        if (!consents.has(patient, purposeOf(request.channel))) throw NoChannelConsent()
        if (request.channel == MessageChannel.EMAIL) {
            val email = patients.email(patient) ?: throw NoEmailOnRecord()
            return Recipient(request.channel, email, SELF, request.language)
        }
        val mobile = patients.mobiles(patient)?.getOrNull(checkNotNull(request.mobileIndex)) ?: throw DeliveryMobileNotOnRecord()
        return Recipient(request.channel, mobile.digits, mobile.relationship, request.language)
    }

    /**
     * Sends [report]'s signed version on its own, as the system, once it is signed (REQ-REPT-012):
     * by WhatsApp if the patient agreed to it, else by SMS if they agreed to that, to their own number
     * if the record has one, else its first; and by email too, if they agreed to it and the record
     * has their address (ADR-081). Nothing goes out when the lab turned this off, a test is
     * sensitive, or the patient agreed to none; the desk sends it then. Heard more than once, it sends once.
     */
    @Transactional
    fun automatically(event: ReportAuthorised) {
        val report = reports.find(event.reportId) ?: return log.warn("Report {} isn't the lab's", event.reportId)
        val version = versions.find(event.versionId) ?: return log.warn("Version {} isn't the lab's", event.versionId)
        onItsOwn(report, version)
    }

    /**
     * Sends the visit's signed report on its own once a payment clears its bill (ADR-072), as it would
     * have gone when it was signed: only if it is held no longer and hasn't gone on its own already.
     */
    @Transactional
    fun paid(event: PaymentReceived) {
        if (event.due > Paise.ZERO) return
        val report = reports.findByVisit(event.visitId)?.takeIf { it.signed } ?: return
        val version = versions.ofReport(report.id).lastOrNull() ?: return
        onItsOwn(report, version)
    }

    /**
     * Sends [version] of [report] on its own, unless it went already or something withholds it: the
     * lab turned that off, its bill is due (ADR-072) or a test is sensitive. An amended version also
     * goes to everyone who had an earlier one (plan §3.5, ADR-073), whether or not the lab sends
     * reports on their own, by the same channel and number while the patient's consent and record
     * still allow it.
     */
    private fun onItsOwn(
        report: Report,
        version: ReportVersion,
    ) {
        val automatic = settings.current().automatic
        // An amended or final version goes to everyone who had the one it replaces, whatever the setting (ADR-073, ADR-076).
        val replaces = version.number > 1
        if ((!automatic && !replaces) || deliveries.hasAutomatic(version.id)) return
        val visit = visits.find(report.visitId) ?: return log.warn("Report {}'s visit isn't the lab's", report.id)
        val patient = visit.patientId
        val hold = heldFor(visit.id)
        when {
            hold != null -> return withhold(report, version, hold.reason.code)
            sensitive(visit.items.map { it.testVersionId }) -> return withhold(report, version, "sensitive")
        }
        val own = if (automatic) automaticTargets(patient) else null
        val recipients =
            (if (replaces) earlierRecipients(report, patient) + earlierDoctors(report, visit) else emptyList())
                .plus((own as? Targets)?.recipients.orEmpty())
                .distinctBy { it.channel to it.address }
        if (recipients.isEmpty()) return withhold(report, version, (own as? Withheld)?.reason ?: "no-recipient")
        recipients.forEach { issue(report, version, patient, it, requester = null) }
    }

    private fun withhold(
        report: Report,
        version: ReportVersion,
        reason: String,
    ) {
        auditLog.record(
            AuditEntry(
                "reporting.delivery.withheld",
                ENTITY,
                null,
                Purpose.CARE,
                mapOf("report" to report.id.value, "version" to version.id.value, "reason" to reason),
            ),
        )
    }

    /**
     * Who [patient]'s report goes to on its own: by WhatsApp if they agreed to it, else SMS, to their
     * own number if the record has one, else its first; and by email to their own address if they
     * agreed to that (ADR-081). Or why it goes to no one: no-consent, no-mobile or no-email.
     */
    private fun automaticTargets(patient: PatientId): AutomaticTarget {
        val channels = consentedChannels(patient)
        if (channels.isEmpty()) return Withheld("no-consent")
        val language = languageOf(patient)
        val textChannel = channels.firstOrNull { it != MessageChannel.EMAIL }
        val text =
            textChannel?.let { channel ->
                val mobiles = patients.mobiles(patient).orEmpty()
                (mobiles.firstOrNull { it.relationship == SELF } ?: mobiles.firstOrNull())
                    ?.let { Recipient(channel, it.digits, it.relationship, language) }
            }
        val email =
            if (MessageChannel.EMAIL in channels) {
                patients.email(patient)?.let { Recipient(MessageChannel.EMAIL, it, SELF, language) }
            } else {
                null
            }
        val recipients = listOfNotNull(text, email)
        return when {
            recipients.isNotEmpty() -> Targets(recipients)
            textChannel != null -> Withheld("no-mobile")
            else -> Withheld("no-email")
        }
    }

    /**
     * Everyone an earlier version of [report] reached or is reaching, each once, by the channel and
     * in the language it went in, while the number or address is still on [patient]'s record and
     * they still agree to reports by that channel (ADR-073). A link the lab withdrew reached nobody
     * it should have.
     */
    private fun earlierRecipients(
        report: Report,
        patient: PatientId,
    ): List<Recipient> {
        val mobiles = patients.mobiles(patient).orEmpty()
        val email = patients.email(patient)
        val channels = consentedChannels(patient)
        return deliveries
            .ofReport(report.id)
            .filter { it.status != DeliveryStatus.FAILED && it.withdrawnAt == null && !it.toDoctor && it.channel in channels }
            .distinctBy { it.channel to it.recipient }
            .mapNotNull { earlier ->
                if (earlier.channel == MessageChannel.EMAIL) {
                    email?.takeIf { it == earlier.recipient }?.let { Recipient(earlier.channel, it, SELF, earlier.language) }
                } else {
                    mobiles
                        .firstOrNull { it.digits == earlier.recipient }
                        ?.let { Recipient(earlier.channel, it.digits, it.relationship, earlier.language) }
                }
            }
    }

    /**
     * The referring doctor, if an earlier version of [report] reached them or is reaching them, by
     * the channel and in the language it went in, while [visit] still names them and the lab still
     * has the number it went to (ADR-080).
     */
    private fun earlierDoctors(
        report: Report,
        visit: VisitSummary,
    ): List<Recipient> {
        val doctor = visit.referringDoctor ?: return emptyList()
        val mobile = practitioners.mobile(doctor.id) ?: return emptyList()
        return deliveries
            .ofReport(report.id)
            .filter { it.status != DeliveryStatus.FAILED && it.withdrawnAt == null }
            .filter { it.practitionerId == doctor.id && it.recipient == mobile }
            .distinctBy { it.channel }
            .map { Recipient(it.channel, mobile, REFERRING_DOCTOR, it.language, doctor.id) }
    }

    /**
     * Hears from integration that a delivery's message was sent, or failed for good. The visit's
     * tests are Delivered once the patient's own copy is sent: the referring doctor's copy alone
     * leaves them Released, as the patient has nothing yet (ADR-098).
     */
    @Transactional
    fun messageSent(event: MessageSent) {
        val sent = deliveries.markSent(event.messageId, event.occurredAt) ?: return
        if (!sent.doctorsCopy) orderItems.delivered(sent.visitId)
        log.debug("Delivery message {} sent", event.messageId)
    }

    @Transactional
    fun messageFailed(event: MessageFailed) {
        if (deliveries.markFailed(event.messageId, event.occurredAt)) {
            auditLog.record(
                AuditEntry("reporting.delivery.failed", ENTITY, null, Purpose.CARE, mapOf("messageId" to event.messageId.value)),
            )
        }
    }

    private fun heldFor(visit: VisitId): DuesHold? = releases.heldFor(visit)

    /** The lab's delivery settings. */
    @Transactional(readOnly = true)
    fun settings(): DeliverySettings {
        policy.require(ReportingPermissions.CONFIGURE_DELIVERY, Purpose.CARE)
        return settings.current()
    }

    /** Changes the lab's delivery settings, if they are still at [expectedVersion]. */
    @Transactional
    fun changeSettings(
        expectedVersion: Int,
        automatic: Boolean,
        linkDays: Int,
        holdForDues: Boolean,
    ): DeliverySettings {
        policy.require(ReportingPermissions.CONFIGURE_DELIVERY, Purpose.CARE)
        if (linkDays !in DeliverySettings.LINK_DAYS) throw InvalidDeliverySettings(listOf(FieldError("linkDays", "OutOfRange")))
        val changed = DeliverySettings(automatic, linkDays, expectedVersion + 1, holdForDues)
        val user = checkNotNull(ActorContext.current().userId) { "Staff change the settings" }
        if (!settings.save(changed, expectedVersion, clock.nowMicros(), user)) throw StaleVersion()
        auditLog.record(
            AuditEntry(
                "reporting.delivery-settings.changed",
                "reporting.delivery-settings",
                TenantContext.current().value,
                Purpose.CARE,
                mapOf("automatic" to automatic, "linkDays" to linkDays, "holdForDues" to holdForDues),
            ),
        )
        return changed
    }

    private sealed interface AutomaticTarget

    /** Who a delivery goes to: a mobile number by WhatsApp or SMS, or an email address, and whose it is. */
    private data class Recipient(
        val channel: MessageChannel,
        val address: String,
        val relationship: String,
        val language: String,
        /** The referring doctor, for the doctor's copy (ADR-080). */
        val doctor: PractitionerId? = null,
    )

    /** Who a report goes to on its own. */
    private data class Targets(
        val recipients: List<Recipient>,
    ) : AutomaticTarget

    /**
     * Why a report didn't go out on its own: dues, sensitive, no-consent, no-mobile, no-email, or
     * no-recipient for an amendment that no one can be sent.
     */
    private data class Withheld(
        val reason: String,
    ) : AutomaticTarget

    /** Queues the message with a new link to [version], and records the delivery; null if the version went out on its own already. */
    private fun issue(
        report: Report,
        version: ReportVersion,
        patient: PatientId,
        recipient: Recipient,
        requester: UserId?,
    ): Delivery? {
        val now = clock.nowMicros()
        val token = PatientLinkToken.issue(TenantContext.current())
        val message = queueMessage(version, patient, recipient, token)
        val delivery =
            Delivery(
                id = Ids.new(),
                reportId = report.id,
                versionId = version.id,
                patientId = patient,
                channel = recipient.channel,
                recipient = recipient.address,
                relationship = recipient.relationship,
                language = recipient.language,
                tokenHash = token.hash,
                messageId = message,
                status = DeliveryStatus.QUEUED,
                requestedBy = requester,
                queuedAt = now,
                sentAt = null,
                failedAt = null,
                expiresAt = expiryFrom(now),
                failedChecks = 0,
                lockedUntil = null,
                opening = null,
                openedAt = null,
                practitionerId = recipient.doctor,
            )
        // Two hearings of one signing race only on the automatic delivery; the loser's message is rolled back with it.
        if (!deliveries.insert(delivery)) {
            check(requester == null) { "A delivery the desk asked for is always new" }
            throw AutomaticDeliveryRaced()
        }
        orderItems.released(report.visitId)
        auditLog.record(
            AuditEntry(
                "reporting.delivery.queued",
                ENTITY,
                delivery.id,
                Purpose.CARE,
                mapOf(
                    "report" to report.id.value,
                    "version" to version.id.value,
                    "channel" to recipient.channel.code,
                    "relationship" to recipient.relationship,
                    "messageId" to message.value,
                    "automatic" to (requester == null),
                    "toDoctor" to (recipient.doctor != null),
                ),
            ),
        )
        return delivery
    }

    /** Queues the message that carries [token]'s link to [recipient], with [patient]'s privacy page. */
    private fun queueMessage(
        version: ReportVersion,
        patient: PatientId,
        recipient: Recipient,
        token: PatientLinkToken,
    ): MessageId =
        messaging.send(
            OutboundMessage(
                channel = recipient.channel,
                recipient = recipient.address,
                template = templateFor(version, recipient),
                language = recipient.language,
                parameters =
                    buildMap {
                        put("labName", MessageNames.labName(version.summary.labName))
                        put("link", pages.link(links, token))
                        // The privacy page is the patient's own: the doctor's copy doesn't carry it.
                        if (recipient.doctor == null) put("privacy", consents.privacyLink(patient))
                    },
                sensitive = true,
            ),
        )

    private fun templateFor(
        version: ReportVersion,
        recipient: Recipient,
    ): String {
        val amended = version.amendmentReason != null
        return when {
            recipient.doctor != null && amended -> DOCTOR_AMENDED_TEMPLATE
            recipient.doctor != null -> DOCTOR_TEMPLATE
            amended -> AMENDED_TEMPLATE
            else -> TEMPLATE
        }
    }

    /** When a link sent at [now] stops opening: the lab's period of days later, at the end of that day in IST. */
    private fun expiryFrom(now: Instant): Instant {
        val lastDay = now.atZone(IST).toLocalDate().plus(settings.current().linkLifetime)
        return lastDay.plusDays(1).atStartOfDay(IST).toInstant()
    }

    private fun sensitive(testVersions: Collection<TestVersionId>): Boolean =
        tests.versions(testVersions.toSet()).values.any { it.sensitive }

    private fun consentedChannels(patient: PatientId): List<MessageChannel> =
        CHANNELS.filter { consents.has(patient, purposeOf(it)) }

    private fun languageOf(patient: PatientId): String = consents.language(patient)?.takeIf { it in LANGUAGES } ?: LANGUAGES.first()

    private fun seen(visitId: VisitId): Report {
        policy.require(ReportingPermissions.DELIVER, Purpose.CARE)
        return visible(visitId) ?: throw ResourceNotFound("report")
    }

    /** [visitId]'s report, if it has one at a site the staff member may deliver from. */
    private fun visible(visitId: VisitId): Report? =
        reports.findByVisit(visitId)?.takeIf { policy.allows(ReportingPermissions.DELIVER, it.siteId) }

    private fun noReport(): DeliveryOptions =
        DeliveryOptions(
            report = null,
            patient = null,
            sensitive = false,
            mobiles = emptyList(),
            email = null,
            channels = emptyList(),
            language = LANGUAGES.first(),
            heldForDues = null,
            beingAmended = false,
            interim = false,
            versionUnsent = false,
            referrer = null,
            letterhead = false,
            deliveries = emptyList(),
            versionNumbers = emptyMap(),
            senders = emptyMap(),
        )

    companion object {
        const val ENTITY = "reporting.delivery"
        const val TEMPLATE = "reporting.report-ready"

        /** The message that carries an amended version's link (ADR-073). */
        const val AMENDED_TEMPLATE = "reporting.report-amended"
        const val SELF = "self"

        /** Whose number a doctor's copy went to (ADR-080). */
        const val REFERRING_DOCTOR = "referring-doctor"

        /** The messages that carry the doctor's copy, first and amended (ADR-080). */
        const val DOCTOR_TEMPLATE = "reporting.doctor-report-ready"
        const val DOCTOR_AMENDED_TEMPLATE = "reporting.doctor-report-amended"

        /** The languages the report's messages and page are written in. */
        val LANGUAGES = listOf("en", "hi")

        /** WhatsApp first: the main channel (plan §11). */
        private val CHANNELS = listOf(MessageChannel.WHATSAPP, MessageChannel.SMS, MessageChannel.EMAIL)
        private val log = LoggerFactory.getLogger(DeliverReports::class.java)

        fun purposeOf(channel: MessageChannel): String =
            when (channel) {
                MessageChannel.WHATSAPP -> ConsentPurposes.REPORT_BY_WHATSAPP
                MessageChannel.SMS -> ConsentPurposes.REPORT_BY_SMS
                MessageChannel.EMAIL -> ConsentPurposes.REPORT_BY_EMAIL
            }
    }
}

/**
 * Another hearing of the same signing recorded its automatic delivery first. The listener's
 * transaction rolls back, with its message; the event counts as handled.
 */
internal class AutomaticDeliveryRaced : RuntimeException("The version's automatic delivery was recorded by another hearing")

/** Hears of signed reports and of delivery messages sent or failed. */
@Component
internal class DeliveryListener(
    private val deliver: DeliverReports,
) {
    @TenantEventListener
    fun on(event: ReportAuthorised) {
        try {
            deliver.automatically(event)
        } catch (_: AutomaticDeliveryRaced) {
            log.info("Report {}'s version {} went out on its own already", event.reportId, event.versionId)
        }
    }

    @TenantEventListener
    fun on(event: PaymentReceived) {
        try {
            deliver.paid(event)
        } catch (_: AutomaticDeliveryRaced) {
            log.info("Visit {}'s report went out on its own already", event.visitId)
        }
    }

    @TenantEventListener
    fun on(event: MessageSent) = deliver.messageSent(event)

    @TenantEventListener
    fun on(event: MessageFailed) = deliver.messageFailed(event)

    private companion object {
        val log = LoggerFactory.getLogger(DeliveryListener::class.java)
    }
}
