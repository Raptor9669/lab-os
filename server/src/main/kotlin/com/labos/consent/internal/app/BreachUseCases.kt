package com.labos.consent.internal.app

import com.labos.consent.events.BreachRecorded
import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.BreachRecipientRepository
import com.labos.consent.internal.db.BreachRepository
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.domain.AssessmentAsked
import com.labos.consent.internal.domain.BoardExtension
import com.labos.consent.internal.domain.BoardNotIntimated
import com.labos.consent.internal.domain.BreachAssessment
import com.labos.consent.internal.domain.BreachClosed
import com.labos.consent.internal.domain.BreachClosure
import com.labos.consent.internal.domain.BreachEvent
import com.labos.consent.internal.domain.BreachEventKind
import com.labos.consent.internal.domain.BreachIncident
import com.labos.consent.internal.domain.BreachNotAssessed
import com.labos.consent.internal.domain.BreachNoticeDocument
import com.labos.consent.internal.domain.BreachObligationsOutstanding
import com.labos.consent.internal.domain.BreachReported
import com.labos.consent.internal.domain.InvalidBreach
import com.labos.consent.internal.domain.NobodyUnreachable
import com.labos.consent.internal.domain.NoticeDetails
import com.labos.consent.internal.domain.NoticeNotPublished
import com.labos.consent.internal.domain.Notified
import com.labos.consent.internal.domain.Obligation
import com.labos.consent.internal.domain.ObligationDone
import com.labos.consent.internal.domain.ObligationNotRequired
import com.labos.consent.internal.domain.ObligationStanding
import com.labos.consent.internal.domain.ObligationStatus
import com.labos.consent.internal.domain.PatientNotice
import com.labos.consent.internal.domain.PatientSelection
import com.labos.consent.internal.domain.RecipientCounts
import com.labos.consent.internal.domain.RecipientStatus
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** An incident as the register shows it: where each duty stands now, how its patients stand, and its timeline. */
internal data class ShownBreach(
    val incident: BreachIncident,
    val obligations: List<ObligationStanding>,
    val patients: RecipientCounts,
    val timeline: List<BreachEvent>,
)

/** A notice about an incident, in one language: as it was sent, or as it would be made now. */
internal data class ShownNotice(
    val document: BreachNoticeDocument,
    val sent: Boolean,
    val languages: List<String>,
)

/** The patients an admin added to an incident, those already on it, and the numbers the lab has no patient for. */
internal data class PatientsAdded(
    val added: Int,
    val alreadyIncluded: Int,
    val unknownNumbers: List<String>,
    val breach: ShownBreach,
)

/** What every breach use case needs: reading an incident, showing it, recording its steps and auditing them. */
@Component
internal class BreachRegister(
    private val breaches: BreachRepository,
    private val recipients: BreachRecipientRepository,
    private val notices: NoticeRepository,
    private val properties: BreachProperties,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    fun now(): Instant = clock.nowMicros()

    fun show(incident: BreachIncident): ShownBreach {
        val patients = recipients.recipientCounts(incident.id)
        return ShownBreach(
            incident = incident,
            obligations = incident.obligations(now(), properties.deadlines, patientsTold(incident, patients)),
            patients = patients,
            timeline = breaches.events(incident.id),
        )
    }

    /** Where each of [incident]'s duties stands at [now]. */
    fun obligations(
        incident: BreachIncident,
        now: Instant,
    ): List<ObligationStanding> =
        incident.obligations(now, properties.deadlines, patientsTold(incident, recipients.recipientCounts(incident.id)))

    /** [incident]'s duties still due at [now]; an incident closes only when there are none. */
    fun outstanding(
        incident: BreachIncident,
        now: Instant,
    ): List<Obligation> =
        obligations(incident, now)
            .filter { it.status == ObligationStatus.DUE || it.status == ObligationStatus.OVERDUE }
            .map { it.obligation }

    /**
     * When the last of [incident]'s patients was told, once nobody on its list is left to tell;
     * null until then, and while nobody is listed. A drill tells nobody, so its patients count as
     * told when its notice was fixed.
     */
    private fun patientsTold(
        incident: BreachIncident,
        patients: RecipientCounts,
    ): Instant? = if (patients.everyoneTold) recipients.toldBetween(incident.id).second ?: incident.patientNoticeFixed else null

    fun find(id: UUID): BreachIncident = breaches.find(id) ?: throw ResourceNotFound(ENTITY)

    /** Incident [id], locked, while it is open. */
    fun open(id: UUID): BreachIncident {
        val incident = breaches.findForUpdate(id) ?: throw ResourceNotFound(ENTITY)
        if (incident.closure != null) throw BreachClosed()
        return incident
    }

    /** The assessment of [incident], which must say it is a personal data breach for the Board and the patients to be told. */
    fun personal(incident: BreachIncident): BreachAssessment {
        val assessment = incident.assessment ?: throw BreachNotAssessed()
        if (!assessment.asked.personalData) throw ObligationNotRequired()
        return assessment
    }

    /** The lab's details from its latest published notice, which the notices name it by. */
    fun details(): NoticeDetails = notices.latestVersion(PatientNotice.TEMPLATE)?.details ?: throw NoticeNotPublished()

    /** The member of staff taking the step. */
    fun staff(): UUID = requireNotNull(ActorContext.current().userId) { "Only staff work the breach register" }.value

    /** Adds [event] to incident [breachId]'s timeline, and audits it as [action] with [detail]. */
    fun record(
        breachId: UUID,
        event: BreachEvent,
        action: String,
        detail: Map<String, Any> = emptyMap(),
    ) {
        breaches.insertEvent(breachId, event)
        auditLog.record(AuditEntry(action = action, entityType = ENTITY, entityId = breachId, purpose = Purpose.STATUTORY, detail = detail))
    }

    val deadlines get() = properties.deadlines

    companion object {
        const val ENTITY = "consent.breach-incident"
    }
}

/** Reporting a suspected incident, which anyone on staff can do (REQ-CONS-008, ADR-034). */
@Service
internal class ReportBreach(
    private val policy: Policy,
    private val register: BreachRegister,
    private val breaches: BreachRepository,
    private val events: ApplicationEventPublisher,
) {
    /** Puts [reported] in the register. Only the lab admin reports a drill. */
    @Transactional
    fun report(reported: BreachReported): ShownBreach {
        policy.require(ConsentPermissions.REPORT_BREACH, Purpose.STATUTORY)
        if (reported.drill) policy.require(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
        val now = register.now()
        reported.problems(now).takeIf { it.isNotEmpty() }?.let { throw InvalidBreach(it) }
        val by = register.staff()
        val incident =
            BreachIncident(
                id = Ids.new(),
                drill = reported.drill,
                summary = reported.summary.trim(),
                description = reported.description.trim(),
                location = reported.location?.trim(),
                occurredFrom = reported.occurredFrom?.notAfter(now),
                occurredUntil = reported.occurredUntil?.notAfter(now),
                awareAt = reported.awareAt.notAfter(now),
                reportedAt = now,
                reportedBy = by,
                assessment = null,
                certIn = null,
                boardIntimation = null,
                boardExtension = null,
                boardReport = null,
                patientNoticeFixed = null,
                closure = null,
            )
        breaches.insert(incident)
        register.record(
            incident.id,
            BreachEvent(Ids.new(), now, by, BreachEventKind.REPORTED),
            "consent.breach.reported",
            mapOf("awareAt" to incident.awareAt.toString(), "drill" to incident.drill),
        )
        events.publishEvent(BreachRecorded(Ids.new(), TenantContext.current(), now, incident.id, incident.awareAt, incident.drill))
        return register.show(incident)
    }
}

/**
 * The lab admin's work on the breach register (REQ-CONS-008, REQ-CONS-009): assessing each
 * incident, its notes, its notices, what CERT-In and the Board were told, and closing it.
 */
@Service
internal class WorkBreaches(
    private val policy: Policy,
    private val register: BreachRegister,
    private val breaches: BreachRepository,
    private val recipients: BreachRecipientRepository,
    private val writer: BreachNoticeWriter,
) {
    /** The open incidents, the one aware of first at the top; or, when [open] is false, the latest closed ones. */
    @Transactional(readOnly = true)
    fun list(open: Boolean): List<ShownBreach> {
        policy.require(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
        return (if (open) breaches.open() else breaches.closed(CLOSED_SHOWN)).map(register::show)
    }

    @Transactional(readOnly = true)
    fun find(id: UUID): ShownBreach {
        policy.require(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
        return register.show(register.find(id))
    }

    /** Records [asked] as the next version of incident [id]'s assessment, if [expectedVersion] is still the latest. */
    @Transactional
    fun assess(
        id: UUID,
        expectedVersion: Int,
        asked: AssessmentAsked,
    ): ShownBreach {
        policy.require(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
        val incident = register.open(id)
        if (incident.assessmentVersion != expectedVersion) throw StaleVersion()
        asked.problems().takeIf { it.isNotEmpty() }?.let { throw InvalidBreach(it) }
        val now = register.now()
        val assessment = BreachAssessment(expectedVersion + 1, now, register.staff(), asked)
        breaches.insertAssessment(id, assessment)
        register.record(
            id,
            BreachEvent(Ids.new(), now, assessment.assessedBy, BreachEventKind.ASSESSED, version = assessment.version),
            "consent.breach.assessed",
            mapOf(
                "version" to assessment.version,
                "personalData" to asked.personalData,
                "certIn" to asked.certIn,
                "kind" to asked.kind.code,
            ),
        )
        return register.show(incident.copy(assessment = assessment))
    }

    /** Adds [text] to incident [id]'s timeline. */
    @Transactional
    fun note(
        id: UUID,
        text: String,
    ): ShownBreach {
        policy.require(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
        val incident = register.open(id)
        if (text.isBlank()) throw InvalidBreach(listOf(FieldError("text", "Required")))
        val now = register.now()
        register.record(id, BreachEvent(Ids.new(), now, register.staff(), BreachEventKind.NOTE, note = text.trim()), "consent.breach.noted")
        return register.show(incident)
    }

    /** The patients' notice for incident [id], in [language] when the template has it: as fixed, else as it would be made now. */
    @Transactional(readOnly = true)
    fun patientNotice(
        id: UUID,
        language: String?,
    ): ShownNotice {
        policy.require(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
        val incident = register.find(id)
        val fixed = breaches.patientNotice(id)
        val documents =
            fixed ?: run {
                register.personal(incident)
                writer.patients(incident, register.details())
            }
        val document = documents.firstOrNull { it.language == language } ?: documents.first()
        return ShownNotice(document, sent = fixed != null, languages = documents.map { it.language })
    }

    /** The Board's [obligation] notice for incident [id]: as sent, else as it would be made now. */
    @Transactional(readOnly = true)
    fun boardNotice(
        id: UUID,
        obligation: Obligation,
    ): ShownNotice {
        policy.require(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
        val incident = register.find(id)
        val sent = breaches.boardNotice(id, obligation)
        val document = sent ?: makeBoardNotice(incident, obligation)
        return ShownNotice(document, sent = sent != null, languages = listOf(document.language))
    }

    /**
     * Records that [obligation] was done for incident [id] at [at], with the [reference] given
     * back. A notice to the Board is made now, and kept as it was sent.
     */
    @Transactional
    fun recordNotified(
        id: UUID,
        obligation: Obligation,
        at: Instant,
        reference: String?,
    ): ShownBreach {
        policy.require(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
        val incident = register.open(id)
        val now = register.now()
        val standing = register.obligations(incident, now).first { it.obligation == obligation }
        if (standing.doneAt != null) throw ObligationDone()
        if (standing.status == ObligationStatus.NOT_REQUIRED) throw ObligationNotRequired()
        timeProblems("at", at, incident.awareAt, now)?.let { throw InvalidBreach(listOf(it)) }
        val notice = if (obligation == Obligation.CERT_IN) null else makeBoardNotice(incident, obligation)
        val notified = Notified(at.notAfter(now), reference?.trim())
        breaches.recordNotified(id, obligation, notified, notice)
        val kind =
            when (obligation) {
                Obligation.CERT_IN -> BreachEventKind.CERT_IN_REPORTED
                Obligation.BOARD_INTIMATION -> BreachEventKind.BOARD_INTIMATED
                else -> BreachEventKind.BOARD_REPORTED
            }
        register.record(
            id,
            BreachEvent(Ids.new(), notified.at, register.staff(), kind, reference = notified.reference),
            "consent.breach.notified",
            buildMap {
                put("obligation", obligation.code)
                put("at", notified.at.toString())
                notified.reference?.let { put("reference", it) }
            },
        )
        val updated =
            when (obligation) {
                Obligation.CERT_IN -> incident.copy(certIn = notified)
                Obligation.BOARD_INTIMATION -> incident.copy(boardIntimation = notified)
                else -> incident.copy(boardReport = notified)
            }
        return register.show(updated)
    }

    /** Records [until], the later date the Board allowed for incident [id]'s report, with its [reference]. */
    @Transactional
    fun extendBoardReport(
        id: UUID,
        until: Instant,
        reference: String,
    ): ShownBreach {
        policy.require(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
        val incident = register.open(id)
        register.personal(incident)
        if (incident.boardReport != null) throw ObligationDone()
        if (until <= incident.awareAt + register.deadlines.boardReport) throw InvalidBreach(listOf(FieldError("until", "TooEarly")))
        val extension = BoardExtension(until.truncatedTo(ChronoUnit.MICROS), reference.trim())
        breaches.extendBoardReport(id, extension)
        register.record(
            id,
            BreachEvent(
                Ids.new(),
                register.now(),
                register.staff(),
                BreachEventKind.BOARD_EXTENDED,
                reference = extension.reference,
                until = extension.until,
            ),
            "consent.breach.board-extended",
            mapOf("until" to extension.until.toString(), "reference" to extension.reference),
        )
        return register.show(incident.copy(boardExtension = extension))
    }

    /** Closes incident [id] with [lessons], once each duty is done or not required. */
    @Transactional
    fun close(
        id: UUID,
        lessons: String,
    ): ShownBreach {
        policy.require(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
        val incident = register.open(id)
        if (incident.assessment == null) throw BreachNotAssessed()
        val now = register.now()
        if (register.outstanding(incident, now).isNotEmpty()) throw BreachObligationsOutstanding()
        if (lessons.isBlank()) throw InvalidBreach(listOf(FieldError("lessons", "Required")))
        val closure = BreachClosure(lessons.trim(), now, register.staff())
        breaches.close(id, closure)
        register.record(id, BreachEvent(Ids.new(), now, closure.closedBy, BreachEventKind.CLOSED), "consent.breach.closed")
        return register.show(incident.copy(closure = closure))
    }

    private fun makeBoardNotice(
        incident: BreachIncident,
        obligation: Obligation,
    ): BreachNoticeDocument {
        register.personal(incident)
        val details = register.details()
        return if (obligation == Obligation.BOARD_INTIMATION) {
            writer.boardIntimation(incident, details)
        } else {
            val intimated = incident.boardIntimation ?: throw BoardNotIntimated()
            val (first, last) = recipients.toldBetween(incident.id)
            writer.boardReport(incident, details, intimated.at, Intimations(recipients.recipientCounts(incident.id), first, last))
        }
    }

    private companion object {
        const val CLOSED_SHOWN = 100
    }
}

/**
 * Telling an incident's affected patients (REQ-CONS-009): the admin chooses them, the notice is
 * fixed as the first are added, and a background task sends each a message with a link to their
 * privacy page. Those a message can't reach the lab tells another way, and records that it did. A
 * drill counts them and tells none.
 */
@Service
internal class TellBreachPatients(
    private val policy: Policy,
    private val register: BreachRegister,
    private val breaches: BreachRepository,
    private val recipients: BreachRecipientRepository,
    private val patients: Patients,
    private val writer: BreachNoticeWriter,
    private val sender: BreachPatientMessages,
) {
    @Transactional
    fun tell(
        id: UUID,
        selection: PatientSelection,
    ): PatientsAdded {
        policy.require(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
        val incident = register.open(id)
        register.personal(incident)
        val details = register.details()
        val (chosen, unknown) = resolve(selection)
        val now = register.now()
        val fixed = incident.patientNoticeFixed ?: now.also { breaches.fixPatientNotice(id, writer.patients(incident, details), it) }
        val added = recipients.addRecipients(id, chosen, if (incident.drill) RecipientStatus.HELD else RecipientStatus.WAITING, now)
        register.record(
            id,
            BreachEvent(Ids.new(), now, register.staff(), BreachEventKind.PATIENTS_ADDED, count = added),
            "consent.breach.patients-added",
            mapOf(
                "method" to if (selection is PatientSelection.Numbers) "numbers" else "registered",
                "added" to added,
                "alreadyIncluded" to chosen.size - added,
                "unknownNumbers" to unknown.size,
            ),
        )
        if (!incident.drill && added > 0) sender.schedule(id)
        return PatientsAdded(added, chosen.size - added, unknown, register.show(incident.copy(patientNoticeFixed = fixed)))
    }

    /**
     * Records that the lab told incident [id]'s unreachable patients another way, and [how]: by
     * post, by phone, at the counter. Until it does, the duty to tell the patients stays due.
     */
    @Transactional
    fun toldOtherwise(
        id: UUID,
        how: String,
    ): ShownBreach {
        policy.require(ConsentPermissions.MANAGE_BREACHES, Purpose.STATUTORY)
        val incident = register.open(id)
        if (how.isBlank()) throw InvalidBreach(listOf(FieldError("how", "Required")))
        val now = register.now()
        val told = recipients.markToldOtherwise(id, now)
        if (told == 0) throw NobodyUnreachable()
        register.record(
            id,
            BreachEvent(Ids.new(), now, register.staff(), BreachEventKind.PATIENTS_TOLD_OTHERWISE, note = how.trim(), count = told),
            "consent.breach.patients-told-otherwise",
            mapOf("told" to told),
        )
        return register.show(incident)
    }

    /** The patients [selection] names, and the numbers it gave that the lab has no patient for. */
    private fun resolve(selection: PatientSelection): Pair<List<PatientId>, List<String>> {
        val (chosen, unknown) =
            when (selection) {
                is PatientSelection.Registered -> {
                    if (selection.from != null && selection.until != null && selection.until < selection.from) {
                        throw InvalidBreach(listOf(FieldError("registeredUntil", "BeforeStart")))
                    }
                    patients.registeredBetween(selection.from, selection.until) to emptyList()
                }

                is PatientSelection.Numbers -> {
                    val found = patients.withNumbers(selection.numbers)
                    selection.numbers.mapNotNull(found::get) to selection.numbers.filterNot(found::containsKey)
                }
            }
        if (chosen.isEmpty()) {
            val field = if (selection is PatientSelection.Numbers) "numbers" else "registeredFrom"
            throw InvalidBreach(listOf(FieldError(field, "NoPatients")))
        }
        return chosen.distinct() to unknown
    }
}

/** [this], or [now] if it is later: a browser's clock can run a little fast. */
private fun Instant.notAfter(now: Instant): Instant = minOf(truncatedTo(ChronoUnit.MICROS), now)

/** What is wrong with [at] as the time of a step on an incident the lab became aware of at [awareAt]. */
private fun timeProblems(
    field: String,
    at: Instant,
    awareAt: Instant,
    now: Instant,
): FieldError? =
    when {
        at > now + BreachReported.CLOCK_SKEW -> FieldError(field, "Future")
        at < awareAt -> FieldError(field, "BeforeAware")
        else -> null
    }
