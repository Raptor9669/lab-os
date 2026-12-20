package com.labos.consent.internal.app

import com.labos.consent.Consents
import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.CaptureRepository
import com.labos.consent.internal.db.InvitationRepository
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.domain.Capture
import com.labos.consent.internal.domain.InvitationState
import com.labos.consent.internal.domain.PatientConsents
import com.labos.consent.internal.domain.PatientNotice
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** What a patient consents to, purpose by purpose, for the staff who look after them. */
@Service
internal class FindConsents(
    private val policy: Policy,
    private val patients: Patients,
    private val notices: NoticeRepository,
    private val standings: ConsentStandings,
    private val captures: CaptureRepository,
    private val invitations: InvitationRepository,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun forPatient(patient: PatientId): PatientConsents {
        policy.require(ConsentPermissions.VIEW_CONSENT, Purpose.STATUTORY)
        patients.mobiles(patient) ?: throw ResourceNotFound("patient")
        return standings.of(patient, notices.latestVersion(PatientNotice.TEMPLATE))
    }

    /** [patient]'s invitation [id], where it stands, and the capture that answered it, for the desk to follow (REQ-CONS-004). */
    @Transactional(readOnly = true)
    fun invitation(
        patient: PatientId,
        id: UUID,
    ): InvitationState {
        policy.require(ConsentPermissions.VIEW_CONSENT, Purpose.STATUTORY)
        val invitation = invitations.find(id)?.takeIf { it.patientId == patient } ?: throw ResourceNotFound("consent.invitation")
        return InvitationState(invitation, invitation.statusAt(clock.instant()), captures.answering(id))
    }

    /** [patient]'s capture [id]. */
    @Transactional(readOnly = true)
    fun capture(
        patient: PatientId,
        id: UUID,
    ): Capture {
        policy.require(ConsentPermissions.VIEW_CONSENT, Purpose.STATUTORY)
        return captures.find(id)?.takeIf { it.patientId == patient } ?: throw ResourceNotFound("consent.capture")
    }
}

/**
 * Answers other modules: whether a patient consents to a purpose now, a link to their privacy page
 * for a message to them, and the language they read the notice in. It checks no permission of its own; the use case asking checks its own.
 */
@Service
internal class ConsentLedger(
    private val captures: CaptureRepository,
    private val privacyLinks: PrivacyLinks,
    private val patients: Patients,
) : Consents {
    /**
     * A consent stays with the record it was given on, and a withdrawal counts for the person
     * (ADR-059, REQ-CONS-012): the record's consent holds unless another record of the same person
     * withdrew the purpose after it was given.
     */
    @Transactional(readOnly = true)
    override fun has(
        patient: PatientId,
        purpose: String,
    ): Boolean {
        val givenAt = captures.openGivenAt(patient, purpose) ?: return false
        val others = patients.records(patient)?.all.orEmpty() - patient
        return others.isEmpty() || !captures.withdrewAfter(others, purpose, givenAt)
    }

    @Transactional
    override fun privacyLink(patient: PatientId): String = privacyLinks.issue(patient)

    @Transactional(readOnly = true)
    override fun language(patient: PatientId): String? = captures.latestLanguages(listOf(patient))[patient]
}
