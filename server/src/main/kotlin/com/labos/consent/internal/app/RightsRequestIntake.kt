package com.labos.consent.internal.app

import com.labos.consent.events.RightsRequestOpened
import com.labos.consent.internal.db.CaptureRepository
import com.labos.consent.internal.db.MobileCheckRepository
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.db.RightsRequestRepository
import com.labos.consent.internal.domain.CodeScope
import com.labos.consent.internal.domain.IdentityCheck
import com.labos.consent.internal.domain.IdentityDocument
import com.labos.consent.internal.domain.InvalidRightsRequest
import com.labos.consent.internal.domain.MessageNames
import com.labos.consent.internal.domain.NoticeNotPublished
import com.labos.consent.internal.domain.PatientNotice
import com.labos.consent.internal.domain.PrivacyLink
import com.labos.consent.internal.domain.RequestAsked
import com.labos.consent.internal.domain.RequestChannel
import com.labos.consent.internal.domain.RightsRequest
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.UUID

/** How a patient proves who they are for a rights request (ADR-033). */
internal sealed interface IdentityProof {
    /** A document the staff saw at the desk; only its kind is kept. */
    data class Document(
        val kind: IdentityDocument,
    ) : IdentityProof

    /** A one-time code sent to a number on the record, already accepted by [MobileChecks.attempt]. */
    data class Code(
        val mobileCheckId: UUID,
        val code: String,
    ) : IdentityProof {
        override fun toString(): String = "Code(mobileCheckId=$mobileCheckId)"
    }
}

/**
 * Opens rights requests, for the use cases that take them from the desk and the privacy page, and
 * writes to the patient about them (REQ-CONS-006, ADR-033). It runs in the calling use case's
 * transaction, after the use case has checked its permission.
 */
@Component
internal class RightsRequestIntake(
    private val patients: Patients,
    private val notices: NoticeRepository,
    private val captures: CaptureRepository,
    private val requests: RightsRequestRepository,
    private val mobileChecks: MobileChecks,
    private val checks: MobileCheckRepository,
    private val privacyLinks: PrivacyLinks,
    private val escalations: RightsRequestEscalations,
    private val properties: RightsRequestProperties,
    private val messaging: Messaging,
    private val events: ApplicationEventPublisher,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /**
     * Opens the request [asked] by [patient], received through [channel]: through [link] on the
     * privacy page, else by staff. [proof] checks their identity now, if given. The request is due
     * its type's period from now, and the patient is told when.
     */
    fun open(
        patient: PatientId,
        asked: RequestAsked,
        channel: RequestChannel,
        link: PrivacyLink?,
        proof: IdentityProof?,
    ): RightsRequest {
        val notice = notices.latestVersion(PatientNotice.TEMPLATE) ?: throw NoticeNotPublished()
        asked.problems(notice.languages).takeIf { it.isNotEmpty() }?.let { throw InvalidRightsRequest(it) }
        // One step at a time for a patient, so a code can't back a capture and a request at once.
        captures.lockPatient(patient)
        val now = clock.nowMicros()
        val scope = link?.let { CodeScope.PrivacyPage(it.id) } ?: CodeScope.Desk
        val request =
            RightsRequest(
                id = Ids.new(),
                patientId = patient,
                type = asked.type,
                channel = channel,
                receivedAt = now,
                receivedBy = ActorContext.current().userId?.value,
                privacyLinkId = link?.id,
                language = asked.language,
                details = asked.details.trim(),
                nominee = asked.nominee?.let { it.copy(name = it.name.trim()) },
                dueAt = now + properties.periodFor(asked.type),
                identity = proof?.let { identityCheck(patient, it, scope, now) },
                closure = null,
            )
        requests.insert(request)
        escalations.schedule(request)
        val receipt = write(request, RECEIVED, mapOf("date" to date(now), "due" to date(request.dueAt)))
        events.publishEvent(
            RightsRequestOpened(Ids.new(), TenantContext.current(), now, request.id, patient, request.type.code, request.dueAt),
        )
        auditLog.record(
            AuditEntry(
                action = "consent.rights-request.opened",
                entityType = ENTITY,
                entityId = request.id,
                purpose = Purpose.STATUTORY,
                detail =
                    buildMap {
                        put("patientId", patient.value)
                        put("type", request.type.code)
                        put("channel", channel.code)
                        put("dueAt", request.dueAt.toString())
                        request.identity?.let { putAll(detailOf(it)) }
                        link?.let { put("privacyLinkId", it.id) }
                        receipt?.let { put("messageId", it.value) }
                    },
            ),
        )
        return request
    }

    /** The identity check [proof] amounts to at [now], for [patient]'s request, with a code asked for in [scope]. */
    fun identityCheck(
        patient: PatientId,
        proof: IdentityProof,
        scope: CodeScope,
        now: Instant,
    ): IdentityCheck {
        val by = ActorContext.current().userId?.value
        return when (proof) {
            is IdentityProof.Document -> {
                IdentityCheck.Document(proof.kind, now, requireNotNull(by) { "Only staff see documents" })
            }

            is IdentityProof.Code -> {
                IdentityCheck.Code(mobileChecks.vouching(patient, proof.mobileCheckId, proof.code, scope).id, now, by)
            }
        }
    }

    /** What the audit trail notes of [check]: its method, and the document's kind or the code's check. */
    fun detailOf(check: IdentityCheck): Map<String, Any> =
        when (check) {
            is IdentityCheck.Code -> mapOf("identityMethod" to "code", "mobileCheckId" to check.mobileCheckId)
            is IdentityCheck.Document -> mapOf("identityMethod" to "document", "identityDocument" to check.kind.code)
        }

    /**
     * Writes to the patient about [request] with [template], and a link to their privacy page: to
     * the number their identity was checked with, if a code checked it and the number is still on
     * their record, else to the first number on their record. A patient with no number isn't written to.
     */
    fun write(
        request: RightsRequest,
        template: String,
        parameters: Map<String, String>,
    ): MessageId? {
        val patient = request.patientId
        val numbers = patients.mobiles(patient).orEmpty()
        val checked = (request.identity as? IdentityCheck.Code)?.let { checks.find(it.mobileCheckId) }
        val (mobile, channel) =
            checked?.takeIf { check -> numbers.any { it.digits == check.mobile } }?.let { it.mobile to it.channel }
                ?: numbers.firstOrNull()?.let { it.digits to MessageChannel.SMS }
                ?: return null
        val notice = notices.latestVersion(PatientNotice.TEMPLATE) ?: return null
        return messaging.send(
            OutboundMessage(
                channel = channel,
                mobile = mobile,
                template = template,
                language = request.language,
                parameters =
                    parameters +
                        mapOf(
                            "labName" to MessageNames.labName(notice.details.fiduciaryName),
                            "link" to privacyLinks.issue(patient),
                        ),
                // The link is the patient's credential, so the outbox forgets it once it is sent.
                sensitive = true,
            ),
        )
    }

    fun date(instant: Instant): String = DATE.format(instant.atZone(IST))

    companion object {
        const val ENTITY = "consent.rights-request"
        const val RECEIVED = "consent.rights-request"
        const val ANSWERED = "consent.rights-answer"
        private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")
    }
}
