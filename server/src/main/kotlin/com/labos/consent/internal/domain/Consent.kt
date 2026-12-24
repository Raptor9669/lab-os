package com.labos.consent.internal.domain

import com.labos.identity.PatientId
import java.time.Instant
import java.util.UUID

/** The notice patients consent under: the lab's notice from the `patient` template. */
internal object PatientNotice {
    const val TEMPLATE = "patient"
}

internal enum class CaptureChannel(
    val code: String,
) {
    /** At the lab, on the desk's tablet. */
    DESK("desk"),

    /** On the patient's own phone, from the QR code the desk shows. */
    QR("qr"),

    /** On the web, from a link the lab sends. */
    WEB("web"),
    ;

    companion object {
        fun fromCode(code: String): CaptureChannel = entries.first { it.code == code }
    }
}

/** Why a consent record ended. */
internal enum class ConsentEnd(
    val code: String,
) {
    /** A later capture asked again, and the patient consented again. */
    SUPERSEDED("superseded"),

    /** The patient withdrew it, or left it unticked when asked again. */
    WITHDRAWN("withdrawn"),
}

/** The published notice version a patient was shown. */
internal data class NoticeVersionRef(
    val id: UUID,
    val number: Int,
)

/** A purpose the notice offered, and whether the patient consented to it. */
internal data class PurposeChoice(
    val purpose: String,
    val given: Boolean,
)

/** One occasion on which a patient read the lab's notice and chose (REQ-CONS-003). */
internal data class Capture(
    val id: UUID,
    val patientId: PatientId,
    val notice: NoticeVersionRef,
    /** The language the patient read the notice in. */
    val language: String,
    val channel: CaptureChannel,
    val mobileCheckId: UUID,
    val mobileLastFour: String,
    val capturedAt: Instant,
    /** The member of staff who helped; null when the patient chose on their own phone. */
    val capturedBy: UUID?,
    /** Every purpose the notice offered, in its order. */
    val choices: List<PurposeChoice>,
    /** The invitation the patient answered on their own phone; null at the desk (ADR-031). */
    val invitationId: UUID?,
    /** The parent or guardian who chose for the patient; null when the patient chose (ADR-132). */
    val guardian: Guardian? = null,
) {
    val given: List<String> get() = choices.filter { it.given }.map { it.purpose }
    val declined: List<String> get() = choices.filterNot { it.given }.map { it.purpose }
}

internal enum class ConsentStatus(
    val code: String,
) {
    GIVEN("given"),

    /** Asked, and left unticked. */
    DECLINED("declined"),

    /** Given, then withdrawn without being asked again (ADR-032). */
    WITHDRAWN("withdrawn"),
    NOT_ASKED("not_asked"),
}

/** Where a patient stands on one purpose, since when, and under which notice version. */
internal data class PurposeConsent(
    val purpose: String,
    val status: ConsentStatus,
    val since: Instant?,
    val noticeVersion: Int?,
    /** Whether they withdrew it on another of their merged records, which counts here too (ADR-059). */
    val onOtherRecord: Boolean = false,
)

/** A purpose a patient consented to and hasn't withdrawn. */
internal data class OpenConsent(
    val purpose: String,
    val givenAt: Instant,
    val noticeVersion: Int,
)

/** A capture, and the purposes its notice version offered. */
internal data class CaptureSummary(
    val capturedAt: Instant,
    val noticeVersion: Int,
    val offered: Set<String>,
)

/** A patient's consents, purpose by purpose, and the latest capture behind them. */
internal data class PatientConsents(
    val patientId: PatientId,
    /** Whether the patient may be under 18 today, so a parent or guardian chooses for them (ADR-132). */
    val child: Boolean,
    val purposes: List<PurposeConsent>,
    val lastCapture: Capture?,
) {
    companion object {
        /**
         * Where [patientId] stands on each purpose of the lab's current notice, [currentPurposes],
         * then on any other purpose they still consent to. A purpose is given while a consent
         * record is open, unless [withdrawn] has one from another of the person's records since it
         * was given (REQ-CONS-012). Otherwise it stands as the latest of the captures that offered
         * it (declined) and the withdrawals that ended it (withdrawn); it is not asked when neither
         * has happened.
         */
        fun of(
            patientId: PatientId,
            child: Boolean,
            currentPurposes: List<String>,
            open: List<OpenConsent>,
            captures: List<CaptureSummary>,
            withdrawn: List<WithdrawnConsent>,
            lastCapture: Capture?,
        ): PatientConsents {
            val openByPurpose = open.associateBy { it.purpose }
            val purposes = currentPurposes + (openByPurpose.keys - currentPurposes.toSet()).sorted()
            return PatientConsents(
                patientId = patientId,
                child = child,
                purposes = purposes.map { purpose -> standing(purpose, openByPurpose[purpose], captures, withdrawn) },
                lastCapture = lastCapture,
            )
        }

        private fun standing(
            purpose: String,
            given: OpenConsent?,
            captures: List<CaptureSummary>,
            withdrawn: List<WithdrawnConsent>,
        ): PurposeConsent {
            val asked = captures.filter { purpose in it.offered }.maxByOrNull { it.capturedAt }
            val withdrawal = withdrawn.filter { it.purpose == purpose }.maxByOrNull { it.withdrawnAt }
            return when {
                given != null && (withdrawal == null || !withdrawal.withdrawnAt.isAfter(given.givenAt)) -> {
                    PurposeConsent(purpose, ConsentStatus.GIVEN, given.givenAt, given.noticeVersion)
                }

                withdrawal != null && (asked == null || withdrawal.withdrawnAt.isAfter(asked.capturedAt)) -> {
                    PurposeConsent(
                        purpose,
                        ConsentStatus.WITHDRAWN,
                        withdrawal.withdrawnAt,
                        withdrawal.noticeVersion,
                        withdrawal.onOtherRecord,
                    )
                }

                asked != null -> {
                    PurposeConsent(purpose, ConsentStatus.DECLINED, asked.capturedAt, asked.noticeVersion)
                }

                else -> {
                    PurposeConsent(purpose, ConsentStatus.NOT_ASKED, null, null)
                }
            }
        }
    }
}
