package com.labos.consent.internal.web

import com.labos.consent.internal.app.IdentityProof
import com.labos.consent.internal.domain.ClosureAsked
import com.labos.consent.internal.domain.IdentityCheck
import com.labos.consent.internal.domain.IdentityDocument
import com.labos.consent.internal.domain.InvalidRightsRequest
import com.labos.consent.internal.domain.Nominee
import com.labos.consent.internal.domain.RequestAsked
import com.labos.consent.internal.domain.RequestOutcome
import com.labos.consent.internal.domain.RightsRequest
import com.labos.consent.internal.domain.RightsRequestType
import com.labos.consent.internal.web.api.model.RequestStatus
import com.labos.consent.internal.web.api.model.RequestTimer
import com.labos.platform.FieldError
import com.labos.platform.RetentionEntry
import com.labos.platform.atUtc
import java.time.Duration
import java.time.Instant
import com.labos.consent.internal.web.api.model.IdentityCheck as IdentityCheckView
import com.labos.consent.internal.web.api.model.IdentityDocument as IdentityDocumentView
import com.labos.consent.internal.web.api.model.IdentityProof as IdentityProofView
import com.labos.consent.internal.web.api.model.Nominee as NomineeView
import com.labos.consent.internal.web.api.model.RequestChannel as RequestChannelView
import com.labos.consent.internal.web.api.model.RequestClosing as RequestClosingView
import com.labos.consent.internal.web.api.model.RequestClosure as RequestClosureView
import com.labos.consent.internal.web.api.model.RequestOutcome as RequestOutcomeView
import com.labos.consent.internal.web.api.model.RetentionReason as RetentionReasonView
import com.labos.consent.internal.web.api.model.RightsRequest as RightsRequestView
import com.labos.consent.internal.web.api.model.RightsRequestOpening as RightsRequestOpeningView
import com.labos.consent.internal.web.api.model.RightsRequestType as RightsRequestTypeView

internal fun RightsRequestOpeningView.toAsked(): RequestAsked =
    RequestAsked(
        type = checkNotNull(RightsRequestType.fromCode(type.value)),
        details = details,
        nominee = nominee?.let { Nominee(it.name, it.relationship.value, it.mobile) },
        language = language,
    )

/** The proof [this] describes; a method without its fields is invalid input, at [field]. */
internal fun IdentityProofView.toProof(field: String): IdentityProof =
    when (method) {
        IdentityProofView.Method.DOCUMENT -> {
            IdentityProof.Document(
                IdentityDocument.fromCode(document?.value ?: throw InvalidRightsRequest(listOf(FieldError("$field.document", "Required")))),
            )
        }

        IdentityProofView.Method.CODE -> {
            val missing =
                listOfNotNull(
                    FieldError("$field.mobileCheckId", "Required").takeIf { mobileCheckId == null },
                    FieldError("$field.code", "Required").takeIf { code == null },
                )
            if (missing.isNotEmpty()) throw InvalidRightsRequest(missing)
            IdentityProof.Code(checkNotNull(mobileCheckId), checkNotNull(code))
        }
    }

internal fun RequestClosingView.toAsked(): ClosureAsked = ClosureAsked(RequestOutcome.fromCode(outcome.value), response, kept.orEmpty())

/** [this] as the API shows it, with [initials], and where it stands at [now] against its deadline, escalated [lead] before it. */
internal fun RightsRequest.toView(
    initials: String,
    now: Instant,
    lead: Duration,
): RightsRequestView =
    RightsRequestView(
        id = id,
        patientId = patientId.value,
        patientInitials = initials,
        type = RightsRequestTypeView.forValue(type.code),
        channel = RequestChannelView.forValue(channel.code),
        status = RequestStatus.forValue(status.code),
        receivedAt = receivedAt.atUtc(),
        language = language,
        details = details,
        dueAt = dueAt.atUtc(),
        timer = timerAt(now, lead)?.let { RequestTimer.forValue(it.code) },
        nominee = nominee?.toView(),
        identity =
            identity?.let { check ->
                IdentityCheckView(
                    method = if (check is IdentityCheck.Code) IdentityCheckView.Method.CODE else IdentityCheckView.Method.DOCUMENT,
                    checkedAt = check.checkedAt.atUtc(),
                    document = (check as? IdentityCheck.Document)?.let { IdentityDocumentView.forValue(it.kind.code) },
                )
            },
        closure =
            closure?.let {
                RequestClosureView(RequestOutcomeView.forValue(it.outcome.code), it.response, it.kept, it.closedAt.atUtc())
            },
    )

internal fun Nominee.toView(): NomineeView = NomineeView(name, NomineeView.Relationship.forValue(relationship), mobile)

internal fun RetentionEntry.toView(): RetentionReasonView = RetentionReasonView(key, confirmed, record, period, basis)
