package com.labos.consent.internal.web

import com.labos.consent.internal.app.ConsentChoices
import com.labos.consent.internal.domain.Capture
import com.labos.consent.internal.domain.InvalidInvitation
import com.labos.consent.internal.domain.InvitationState
import com.labos.consent.internal.domain.MobileCheck
import com.labos.consent.internal.domain.PatientConsents
import com.labos.consent.internal.domain.PurposeConsent
import com.labos.consent.internal.domain.Withdrawal
import com.labos.consent.internal.web.api.model.CaptureChannel
import com.labos.consent.internal.web.api.model.ConsentGuardian
import com.labos.consent.internal.web.api.model.ConsentStatus
import com.labos.consent.internal.web.api.model.InvitationRequest
import com.labos.consent.internal.web.api.model.MessageChannel
import com.labos.consent.internal.web.api.model.PurposeChoice
import com.labos.platform.FieldError
import com.labos.platform.atUtc
import com.labos.consent.internal.web.api.model.ConsentCapture as ConsentCaptureView
import com.labos.consent.internal.web.api.model.ConsentChoices as ConsentChoicesView
import com.labos.consent.internal.web.api.model.Invitation as InvitationView
import com.labos.consent.internal.web.api.model.InvitationChannel as InvitationChannelView
import com.labos.consent.internal.web.api.model.InvitationStatus as InvitationStatusView
import com.labos.consent.internal.web.api.model.MobileCheck as MobileCheckView
import com.labos.consent.internal.web.api.model.PatientConsents as PatientConsentsView
import com.labos.consent.internal.web.api.model.PurposeConsent as PurposeConsentView
import com.labos.consent.internal.web.api.model.SentLink as SentLinkView
import com.labos.consent.internal.web.api.model.Withdrawal as WithdrawalView
import com.labos.consent.internal.web.api.model.WithdrawalChannel as WithdrawalChannelView
import com.labos.integration.MessageChannel as Channel

internal fun MessageChannel.toChannel(): Channel = Channel.fromCode(value)

internal fun ConsentChoicesView.toChoices(): ConsentChoices =
    ConsentChoices(noticeVersion, language, purposes, mobileCheckId, code, guardianName)

/** Where a web invitation's link goes: every field the request needs for one. */
internal data class LinkDestination(
    val mobile: String,
    val channel: Channel,
    val language: String,
)

/** Where the request says to send the link; [InvalidInvitation] names each field it is missing. */
internal fun InvitationRequest.sendTo(): LinkDestination {
    val missing =
        listOfNotNull(
            "mobile".takeIf { mobile == null },
            "messageChannel".takeIf { messageChannel == null },
            "language".takeIf { language == null },
        )
    if (missing.isNotEmpty()) throw InvalidInvitation(missing.map { FieldError(it, "Required") })
    return LinkDestination(checkNotNull(mobile), checkNotNull(messageChannel).toChannel(), checkNotNull(language))
}

internal fun InvitationState.toView(): InvitationView =
    InvitationView(
        id = invitation.id,
        channel = InvitationChannelView.forValue(invitation.channel.code),
        status = InvitationStatusView.forValue(status.code),
        issuedAt = invitation.issuedAt.atUtc(),
        expiresAt = invitation.expiresAt.atUtc(),
        sentTo =
            invitation.sentTo?.let {
                SentLinkView(
                    mobileLastFour = it.mobileLastFour,
                    relationship = it.relationship,
                    channel = MessageChannel.forValue(it.channel.code),
                )
            },
        captureId = capture?.id,
    )

internal fun MobileCheck.toView(): MobileCheckView =
    MobileCheckView(id, MessageChannel.forValue(channel.code), mobileLastFour, expiresAt.atUtc())

internal fun Capture.toView(): ConsentCaptureView =
    ConsentCaptureView(
        id = id,
        patientId = patientId.value,
        noticeVersion = notice.number,
        language = language,
        channel = CaptureChannel.forValue(channel.code),
        mobileLastFour = mobileLastFour,
        capturedAt = capturedAt.atUtc(),
        choices = choices.map { PurposeChoice(it.purpose, it.given) },
        guardian = guardian?.let { ConsentGuardian(it.name, ConsentGuardian.Relationship.forValue(it.relationship)) },
    )

internal fun Withdrawal.toView(): WithdrawalView =
    WithdrawalView(id, patientId.value, WithdrawalChannelView.forValue(channel.code), withdrawnAt.atUtc(), purposes)

internal fun PatientConsents.toView(): PatientConsentsView =
    PatientConsentsView(
        patientId.value,
        child,
        purposes.map {
            it.toView()
        },
        lastCapture?.toView(),
    )

private fun PurposeConsent.toView(): PurposeConsentView =
    PurposeConsentView(purpose, ConsentStatus.forValue(status.code), onOtherRecord, since?.atUtc(), noticeVersion)
