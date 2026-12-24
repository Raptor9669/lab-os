package com.labos.consent.internal.app

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.db.CaptureRepository
import com.labos.consent.internal.db.InvitationRepository
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.domain.Capture
import com.labos.consent.internal.domain.CodeScope
import com.labos.consent.internal.domain.Guardian
import com.labos.consent.internal.domain.Invitation
import com.labos.consent.internal.domain.InvitationClosed
import com.labos.consent.internal.domain.InvitationEnd
import com.labos.consent.internal.domain.MobileCheck
import com.labos.consent.internal.domain.MobileNotOnRecord
import com.labos.consent.internal.domain.NoticeNotPublished
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.consent.internal.domain.PatientNotice
import com.labos.consent.internal.domain.WrongCode
import com.labos.identity.PatientId
import com.labos.identity.PatientMobile
import com.labos.identity.Patients
import com.labos.integration.MessageChannel
import com.labos.platform.ActorContext
import com.labos.platform.PatientLinkToken
import com.labos.platform.PermissionDenied
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** What the patient's page shows: the lab's notice, whose record it is, and the numbers a code can go to. */
internal data class InvitationPage(
    val invitation: Invitation,
    val notice: NoticeVersion,
    /** Who the choices are for, without the whole name. */
    val initials: String,
    /** Whether the patient may be under 18, so a parent or guardian answers for them (ADR-132). */
    val child: Boolean,
    /**
     * The numbers on the patient's record that can confirm their choices, each with its place there;
     * the page shows their last four digits only.
     */
    val mobiles: List<IndexedValue<PatientMobile>>,
    /** The code the patient asked for through this invitation, while it is unused, if the page names it. */
    val check: MobileCheck?,
    /** What the patient recorded, once they have. */
    val capture: Capture?,
)

/**
 * The patient answers the desk's invitation on their own phone (REQ-CONS-004, ADR-031): they read
 * the lab's notice, tick the purposes they agree to, ask for a code to a number on their record,
 * and enter it back. Each step runs as the patient the link names, on that patient's record only,
 * and the capture records no member of staff.
 */
@Service
internal class AnswerInvitation(
    private val policy: Policy,
    private val patients: Patients,
    private val notices: NoticeRepository,
    private val invitations: InvitationRepository,
    private val captures: CaptureRepository,
    private val mobileChecks: MobileChecks,
    private val guardians: Guardians,
    private val recorder: ConsentRecorder,
    private val clock: Clock,
) {
    /** The page for [token]'s invitation, with the code [mobileCheckId] the patient was sent through it, if any. */
    @Transactional(readOnly = true)
    fun open(
        token: PatientLinkToken,
        mobileCheckId: UUID?,
    ): InvitationPage {
        policy.require(ConsentPermissions.ANSWER_INVITATION, Purpose.STATUTORY)
        val invitation = invitationFor(token)
        if (!invitation.opensAt(clock.nowMicros())) throw PermissionDenied(ConsentPermissions.ANSWER_INVITATION)
        val patient = invitation.patientId
        val child = guardians.neededFor(patient)
        return InvitationPage(
            invitation = invitation,
            notice = notices.latestVersion(PatientNotice.TEMPLATE) ?: throw NoticeNotPublished(),
            initials = patients.initials(patient) ?: throw ResourceNotFound("patient"),
            child = child,
            mobiles = patients.mobiles(patient).orEmpty().withIndex().filter { !child || Guardian.holds(it.value.relationship) },
            check = mobileCheckId?.let { mobileChecks.unused(patient, it, CodeScope.Invitation(invitation.id)) },
            capture = captures.answering(invitation.id),
        )
    }

    /** Sends a code to the number at [mobileIndex] of the patient's record, by [channel], in [language]. */
    @Transactional
    fun sendCode(
        token: PatientLinkToken,
        mobileIndex: Int,
        channel: MessageChannel,
        language: String,
    ): MobileCheck {
        policy.require(ConsentPermissions.ANSWER_INVITATION, Purpose.STATUTORY)
        val invitation = openInvitationFor(token)
        val number = patients.mobiles(invitation.patientId)?.getOrNull(mobileIndex) ?: throw MobileNotOnRecord()
        guardians.requireConfirming(invitation.patientId, number)
        val notice = mobileChecks.noticeIn(language)
        return mobileChecks.send(invitation.patientId, number, channel, language, notice, CodeScope.Invitation(invitation.id))
    }

    /**
     * Checks the code the patient entered, in a transaction of its own, so that a wrong code counts
     * against the check's tries even though the request fails. Call it before [capture].
     */
    @Transactional(noRollbackFor = [WrongCode::class])
    fun checkCode(
        token: PatientLinkToken,
        mobileCheckId: UUID,
        code: String,
    ) {
        policy.require(ConsentPermissions.ANSWER_INVITATION, Purpose.STATUTORY)
        val invitation = openInvitationFor(token)
        mobileChecks.attempt(invitation.patientId, mobileCheckId, code, CodeScope.Invitation(invitation.id))
    }

    /** Records [choices] through the invitation, once [checkCode] has accepted the code, and closes it as answered. */
    @Transactional
    fun capture(
        token: PatientLinkToken,
        choices: ConsentChoices,
    ): Capture {
        policy.require(ConsentPermissions.ANSWER_INVITATION, Purpose.STATUTORY)
        // Locked, so a second submission waits for the first and then finds the invitation answered.
        val invitation = openInvitationFor(token, lock = true)
        val patient = invitation.patientId
        val notice = recorder.noticeFor(choices)
        val check = mobileChecks.vouching(patient, choices.mobileCheckId, choices.code, CodeScope.Invitation(invitation.id))
        val capture = recorder.record(patient, choices, notice, check, invitation.channel.captureChannel, invitation.id)
        invitations.close(invitation.id, capture.capturedAt, InvitationEnd.ANSWERED)
        return capture
    }

    private fun openInvitationFor(
        token: PatientLinkToken,
        lock: Boolean = false,
    ): Invitation = invitationFor(token, lock).takeIf { it.isOpen(clock.nowMicros()) } ?: throw InvitationClosed()

    /** The invitation [token] belongs to, when it is the current patient's: the link fixes whose record this is. */
    private fun invitationFor(
        token: PatientLinkToken,
        lock: Boolean = false,
    ): Invitation {
        val invitation = if (lock) invitations.findByTokenForUpdate(token.hash) else invitations.findByToken(token.hash)
        val patient = ActorContext.current().patientId?.let(::PatientId)
        return invitation?.takeIf { it.patientId == patient } ?: throw PermissionDenied(ConsentPermissions.ANSWER_INVITATION)
    }
}
