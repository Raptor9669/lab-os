package com.labos.consent.internal.web

import com.labos.consent.internal.app.ConsentChoices
import com.labos.consent.internal.domain.Capture
import com.labos.consent.internal.domain.MobileCheck
import com.labos.consent.internal.domain.PatientConsents
import com.labos.consent.internal.domain.PurposeConsent
import com.labos.consent.internal.web.api.model.CaptureChannel
import com.labos.consent.internal.web.api.model.ConsentStatus
import com.labos.consent.internal.web.api.model.MessageChannel
import com.labos.consent.internal.web.api.model.PurposeChoice
import com.labos.platform.atUtc
import com.labos.consent.internal.web.api.model.ConsentCapture as ConsentCaptureView
import com.labos.consent.internal.web.api.model.ConsentChoices as ConsentChoicesView
import com.labos.consent.internal.web.api.model.MobileCheck as MobileCheckView
import com.labos.consent.internal.web.api.model.PatientConsents as PatientConsentsView
import com.labos.consent.internal.web.api.model.PurposeConsent as PurposeConsentView
import com.labos.integration.MessageChannel as Channel

internal fun MessageChannel.toChannel(): Channel = Channel.fromCode(value)

internal fun ConsentChoicesView.toChoices(): ConsentChoices = ConsentChoices(noticeVersion, language, purposes, mobileCheckId, code)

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
    )

internal fun PatientConsents.toView(): PatientConsentsView =
    PatientConsentsView(
        patientId.value,
        purposes.map {
            it.toView()
        },
        lastCapture?.toView(),
    )

private fun PurposeConsent.toView(): PurposeConsentView =
    PurposeConsentView(purpose, ConsentStatus.forValue(status.code), since?.atUtc(), noticeVersion)
