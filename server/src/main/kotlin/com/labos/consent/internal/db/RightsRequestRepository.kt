package com.labos.consent.internal.db

import com.labos.consent.internal.db.jooq.Tables.NOMINEE
import com.labos.consent.internal.db.jooq.Tables.RIGHTS_REQUEST
import com.labos.consent.internal.db.jooq.tables.records.RightsRequestRecord
import com.labos.consent.internal.domain.IdentityCheck
import com.labos.consent.internal.domain.IdentityDocument
import com.labos.consent.internal.domain.Nominee
import com.labos.consent.internal.domain.RequestChannel
import com.labos.consent.internal.domain.RequestClosure
import com.labos.consent.internal.domain.RequestOutcome
import com.labos.consent.internal.domain.RightsRequest
import com.labos.consent.internal.domain.RightsRequestType
import com.labos.identity.PatientId
import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The two escalations of a request, each recorded once (ADR-033). */
internal enum class EscalationStage(
    val code: String,
) {
    DUE_SOON("due_soon"),
    OVERDUE("overdue"),
    ;

    companion object {
        fun fromCode(code: String): EscalationStage = entries.first { it.code == code }
    }
}

/** The current lab's rights requests and nominees. Row-level security limits every query to that lab. */
@Repository
internal class RightsRequestRepository(
    private val dsl: DSLContext,
) {
    fun insert(request: RightsRequest) {
        dsl
            .insertInto(RIGHTS_REQUEST)
            .set(RIGHTS_REQUEST.ID, request.id)
            .set(RIGHTS_REQUEST.TENANT_ID, TenantContext.current().value)
            .set(RIGHTS_REQUEST.PATIENT_ID, request.patientId.value)
            .set(RIGHTS_REQUEST.TYPE, request.type.code)
            .set(RIGHTS_REQUEST.CHANNEL, request.channel.code)
            .set(RIGHTS_REQUEST.RECEIVED_AT, request.receivedAt.atUtc())
            .set(RIGHTS_REQUEST.RECEIVED_BY, request.receivedBy)
            .set(RIGHTS_REQUEST.PRIVACY_LINK_ID, request.privacyLinkId)
            .set(RIGHTS_REQUEST.LANGUAGE, request.language)
            .set(RIGHTS_REQUEST.DETAILS, request.details)
            .set(RIGHTS_REQUEST.NOMINEE_NAME, request.nominee?.name)
            .set(RIGHTS_REQUEST.NOMINEE_RELATIONSHIP, request.nominee?.relationship)
            .set(RIGHTS_REQUEST.NOMINEE_MOBILE, request.nominee?.mobile)
            .set(RIGHTS_REQUEST.DUE_AT, request.dueAt.atUtc())
            .set(RIGHTS_REQUEST.RETENTION_CLASS, RETENTION_CLASS)
            .execute()
        request.identity?.let { recordIdentity(request.id, it) }
    }

    fun find(id: UUID): RightsRequest? = select(RIGHTS_REQUEST.ID.eq(id)).firstOrNull()

    /** Request [id], locked until the transaction ends, so two changes to it go one after the other. */
    fun findForUpdate(id: UUID): RightsRequest? =
        dsl
            .selectFrom(RIGHTS_REQUEST)
            .where(RIGHTS_REQUEST.ID.eq(id))
            .forUpdate()
            .fetchOne()
            ?.toRequest()

    /** [patient]'s requests, newest first. */
    fun forPatient(patient: PatientId): List<RightsRequest> =
        dsl
            .selectFrom(RIGHTS_REQUEST)
            .where(RIGHTS_REQUEST.PATIENT_ID.eq(patient.value))
            .orderBy(RIGHTS_REQUEST.RECEIVED_AT.desc(), RIGHTS_REQUEST.ID.desc())
            .fetch { it.toRequest() }

    /** The open requests, soonest due first. */
    fun open(): List<RightsRequest> =
        dsl
            .selectFrom(RIGHTS_REQUEST)
            .where(RIGHTS_REQUEST.CLOSED_AT.isNull)
            .orderBy(RIGHTS_REQUEST.DUE_AT, RIGHTS_REQUEST.ID)
            .fetch { it.toRequest() }

    /** The [limit] requests closed last, latest first. */
    fun closed(limit: Int): List<RightsRequest> =
        dsl
            .selectFrom(RIGHTS_REQUEST)
            .where(RIGHTS_REQUEST.CLOSED_AT.isNotNull)
            .orderBy(RIGHTS_REQUEST.CLOSED_AT.desc(), RIGHTS_REQUEST.ID.desc())
            .limit(limit)
            .fetch { it.toRequest() }

    fun recordIdentity(
        id: UUID,
        check: IdentityCheck,
    ) {
        dsl
            .update(RIGHTS_REQUEST)
            .set(RIGHTS_REQUEST.IDENTITY_METHOD, if (check is IdentityCheck.Code) METHOD_CODE else METHOD_DOCUMENT)
            .set(RIGHTS_REQUEST.IDENTITY_DOCUMENT, (check as? IdentityCheck.Document)?.kind?.code)
            .set(RIGHTS_REQUEST.MOBILE_CHECK_ID, (check as? IdentityCheck.Code)?.mobileCheckId)
            .set(RIGHTS_REQUEST.IDENTITY_CHECKED_AT, check.checkedAt.atUtc())
            .set(RIGHTS_REQUEST.IDENTITY_CHECKED_BY, check.checkedBy)
            .where(RIGHTS_REQUEST.ID.eq(id), RIGHTS_REQUEST.IDENTITY_CHECKED_AT.isNull)
            .execute()
    }

    /** Records [stage] of open request [id] at [at]; false when it is closed or the stage was recorded already. */
    fun markEscalated(
        id: UUID,
        stage: EscalationStage,
        at: Instant,
    ): Boolean {
        val column = if (stage == EscalationStage.DUE_SOON) RIGHTS_REQUEST.DUE_SOON_ESCALATED_AT else RIGHTS_REQUEST.OVERDUE_ESCALATED_AT
        return dsl
            .update(RIGHTS_REQUEST)
            .set(column, at.atUtc())
            .where(RIGHTS_REQUEST.ID.eq(id), RIGHTS_REQUEST.CLOSED_AT.isNull, column.isNull)
            .execute() == 1
    }

    fun close(
        id: UUID,
        closure: RequestClosure,
    ) {
        dsl
            .update(RIGHTS_REQUEST)
            .set(RIGHTS_REQUEST.OUTCOME, closure.outcome.code)
            .set(RIGHTS_REQUEST.RESPONSE, closure.response)
            .set(RIGHTS_REQUEST.KEPT, closure.kept.takeIf { it.isNotEmpty() }?.toTypedArray())
            .set(RIGHTS_REQUEST.CLOSED_AT, closure.closedAt.atUtc())
            .set(RIGHTS_REQUEST.CLOSED_BY, closure.closedBy)
            .where(RIGHTS_REQUEST.ID.eq(id), RIGHTS_REQUEST.CLOSED_AT.isNull)
            .execute()
    }

    /** Names [nominee] for [patient], from [request], at [at], replacing the nominee they named before. */
    fun replaceNominee(
        patient: PatientId,
        request: UUID,
        nominee: Nominee,
        at: Instant,
    ) {
        dsl
            .update(NOMINEE)
            .set(NOMINEE.REPLACED_AT, at.atUtc())
            .where(NOMINEE.PATIENT_ID.eq(patient.value), NOMINEE.REPLACED_AT.isNull)
            .execute()
        dsl
            .insertInto(NOMINEE)
            .set(NOMINEE.ID, Ids.new())
            .set(NOMINEE.TENANT_ID, TenantContext.current().value)
            .set(NOMINEE.PATIENT_ID, patient.value)
            .set(NOMINEE.RIGHTS_REQUEST_ID, request)
            .set(NOMINEE.NAME, nominee.name)
            .set(NOMINEE.RELATIONSHIP, nominee.relationship)
            .set(NOMINEE.MOBILE, nominee.mobile)
            .set(NOMINEE.NAMED_AT, at.atUtc())
            .set(NOMINEE.RETENTION_CLASS, NOMINEE_RETENTION_CLASS)
            .execute()
    }

    /** The nominee [patient] names now, if any. */
    fun currentNominee(patient: PatientId): Nominee? =
        dsl
            .selectFrom(NOMINEE)
            .where(NOMINEE.PATIENT_ID.eq(patient.value), NOMINEE.REPLACED_AT.isNull)
            .fetchOne { Nominee(it.name, it.relationship, it.mobile) }

    private fun select(condition: Condition): List<RightsRequest> =
        dsl
            .selectFrom(RIGHTS_REQUEST)
            .where(condition)
            .fetch { it.toRequest() }

    private fun RightsRequestRecord.toRequest(): RightsRequest =
        RightsRequest(
            id = id,
            patientId = PatientId(patientId),
            type = checkNotNull(RightsRequestType.fromCode(type)),
            channel = RequestChannel.fromCode(channel),
            receivedAt = receivedAt.toInstant(),
            receivedBy = receivedBy,
            privacyLinkId = privacyLinkId,
            language = language,
            details = details,
            nominee = nomineeName?.let { Nominee(it, checkNotNull(nomineeRelationship), checkNotNull(nomineeMobile)) },
            dueAt = dueAt.toInstant(),
            identity = identity(),
            closure =
                closedAt?.let {
                    RequestClosure(
                        outcome = RequestOutcome.fromCode(checkNotNull(outcome)),
                        response = checkNotNull(response),
                        kept = kept?.filterNotNull().orEmpty(),
                        closedAt = it.toInstant(),
                        closedBy = checkNotNull(closedBy),
                    )
                },
        )

    private fun RightsRequestRecord.identity(): IdentityCheck? {
        val at = identityCheckedAt?.toInstant() ?: return null
        return when (identityMethod) {
            METHOD_CODE -> IdentityCheck.Code(checkNotNull(mobileCheckId), at, identityCheckedBy)
            else -> IdentityCheck.Document(IdentityDocument.fromCode(checkNotNull(identityDocument)), at, checkNotNull(identityCheckedBy))
        }
    }

    private companion object {
        const val RETENTION_CLASS = "consent.rights-request"
        const val NOMINEE_RETENTION_CLASS = "consent.nominee"
        const val METHOD_CODE = "code"
        const val METHOD_DOCUMENT = "document"
    }
}
