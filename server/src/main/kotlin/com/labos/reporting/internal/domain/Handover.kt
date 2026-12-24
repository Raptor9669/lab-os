package com.labos.reporting.internal.domain

import com.labos.identity.PatientId
import com.labos.identity.PractitionerId
import com.labos.orders.VisitId
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.SiteId
import com.labos.platform.StateConflict
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import java.time.Instant
import java.util.UUID

/**
 * A signed version that one person still has to get (ADR-142): the visit's patient, or a doctor who had
 * an earlier version. It stays open, saying why, until a link reaches them, a print comes out, or staff
 * record that they have it.
 */
data class Handover(
    val id: UUID,
    val reportId: ReportId,
    val versionId: ReportVersionId,
    val siteId: SiteId,
    /** The patient the version names, who for a voided one may no longer be the visit's. */
    val patientId: PatientId,
    /** The doctor it is for; null when it is the patient's. */
    val practitionerId: PractitionerId?,
    val cause: HandoverCause,
    val waiting: HandoverWaiting,
    val openedAt: Instant,
    val closedAs: HandoverClosing? = null,
) {
    val open: Boolean get() = closedAs == null

    /**
     * Where [links] to this person leave it: the version's own links, withdrawn ones left out. A first
     * version has reached them once one link was sent. One that replaces another goes to every number and
     * address the earlier went to, so it has only once each has it.
     */
    fun reachedBy(links: Collection<Delivery>): HandoverReach {
        val best =
            links.groupBy { it.channel to it.recipient }.values.map { sent ->
                sent.minOf { REACH.indexOf(it.status) }
            }.map(REACH::get)
        val reached = if (cause == HandoverCause.SIGNED) best.any { it == DeliveryStatus.SENT } else best.all { it == DeliveryStatus.SENT }
        return when {
            best.isEmpty() -> HandoverReach.Waiting(HandoverWaiting.WITHDRAWN)
            reached -> HandoverReach.Reached
            DeliveryStatus.QUEUED in best -> HandoverReach.Waiting(HandoverWaiting.SENDING)
            else -> HandoverReach.Waiting(HandoverWaiting.FAILED)
        }
    }

    private companion object {
        /** How far a link got, the furthest first. */
        val REACH = listOf(DeliveryStatus.SENT, DeliveryStatus.QUEUED, DeliveryStatus.FAILED)
    }
}

/** Whether a person has a version by its links, or what they still wait for. */
sealed interface HandoverReach {
    data object Reached : HandoverReach

    data class Waiting(
        val reason: HandoverWaiting,
    ) : HandoverReach
}

/** Why a person is to get a version. */
enum class HandoverCause(
    val code: String,
) {
    /** The report's first version, or its first since it was voided. */
    SIGNED("signed"),

    /** It completes an interim they may have. */
    FINAL("final"),

    /** It corrects one they may have. */
    AMENDED("amended"),

    /** They may have it, and it was voided: they are told not to use it. */
    VOIDED("voided"),
    ;

    companion object {
        fun fromCode(code: String): HandoverCause = entries.first { it.code == code }

        /** Why [version], which [replacesOne] or doesn't, goes to someone. */
        fun of(
            version: ReportVersion,
            replacesOne: Boolean,
        ): HandoverCause =
            when {
                version.amendmentReason != null -> AMENDED
                replacesOne -> FINAL
                else -> SIGNED
            }
    }
}

/** Why a person hasn't got a version yet. */
enum class HandoverWaiting(
    val code: String,
) {
    SENDING("sending"),
    FAILED("failed"),

    /** The lab withdrew the link it went by. */
    WITHDRAWN("withdrawn"),
    HELD_FOR_DUES("held-for-dues"),
    SENSITIVE("sensitive"),
    NO_CONSENT("no-consent"),
    NO_MOBILE("no-mobile"),
    NO_EMAIL("no-email"),

    /** The lab turned off sending reports on their own. */
    NOT_AUTOMATIC("not-automatic"),
    VOIDED("voided"),
    ;

    companion object {
        fun fromCode(code: String): HandoverWaiting = entries.first { it.code == code }
    }
}

/** How a handover ended. */
enum class HandoverClosing(
    val code: String,
) {
    SENT("sent"),
    PRINTED("printed"),

    /** Staff gave it to them on paper. */
    HANDED_OVER("handed-over"),

    /** Staff told them, such as by phone. */
    TOLD("told"),

    /** A later version, or voiding the report, took its place. */
    REPLACED("replaced"),
    ;

    companion object {
        const val MAX_NOTE = 500

        /** The ways staff record themselves. */
        val RECORDED = setOf(HANDED_OVER, TOLD)

        fun fromCode(code: String): HandoverClosing = entries.first { it.code == code }
    }
}

/** An open handover, as the desk's list shows it. */
data class OpenHandover(
    val handover: Handover,
    val visitId: VisitId,
    val versionNumber: Int,
    val signedAt: Instant,
)

/** Someone recorded it, or it went, since the list was read. */
class HandoverClosed : StateConflict("REPORTING_HANDOVER_CLOSED", "The report has reached them already")

/** What was recorded about a handover can't be kept. */
class InvalidHandoverRecord(
    errors: List<FieldError>,
) : InvalidInput("REPORTING_HANDOVER_INVALID", "What was recorded isn't valid", errors)
