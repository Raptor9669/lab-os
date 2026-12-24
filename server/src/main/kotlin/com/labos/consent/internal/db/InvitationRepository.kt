package com.labos.consent.internal.db

import com.labos.consent.internal.db.jooq.Tables.INVITATION
import com.labos.consent.internal.db.jooq.tables.records.InvitationRecord
import com.labos.consent.internal.domain.Invitation
import com.labos.consent.internal.domain.InvitationChannel
import com.labos.consent.internal.domain.InvitationEnd
import com.labos.consent.internal.domain.SentLink
import com.labos.identity.PatientId
import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's invitations to consent on the patient's own phone. Row-level security limits every query to that lab. */
@Repository
internal class InvitationRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        invitation: Invitation,
        tokenHash: String,
        message: MessageId?,
    ) {
        check((invitation.sentTo == null) == (message == null)) { "A link sent by message names its message" }
        dsl
            .insertInto(INVITATION)
            .set(INVITATION.ID, invitation.id)
            .set(INVITATION.TENANT_ID, TenantContext.current().value)
            .set(INVITATION.PATIENT_ID, invitation.patientId.value)
            .set(INVITATION.CHANNEL, invitation.channel.code)
            .set(INVITATION.TOKEN_HASH, tokenHash)
            .set(INVITATION.MOBILE, invitation.sentTo?.mobile)
            .set(INVITATION.RELATIONSHIP, invitation.sentTo?.relationship)
            .set(INVITATION.MESSAGE_CHANNEL, invitation.sentTo?.channel?.code)
            .set(INVITATION.MESSAGE_ID, message?.value)
            .set(INVITATION.ISSUED_AT, invitation.issuedAt.atUtc())
            .set(INVITATION.ISSUED_BY, invitation.issuedBy)
            .set(INVITATION.EXPIRES_AT, invitation.expiresAt.atUtc())
            .set(INVITATION.RETENTION_CLASS, RETENTION_CLASS)
            .execute()
    }

    fun find(id: UUID): Invitation? = dsl.selectFrom(INVITATION).where(INVITATION.ID.eq(id)).fetchOne()?.toInvitation()

    /** The invitation whose link's token hashes to [tokenHash]. */
    fun findByToken(tokenHash: String): Invitation? =
        dsl
            .selectFrom(INVITATION)
            .where(INVITATION.TOKEN_HASH.eq(tokenHash))
            .fetchOne()
            ?.toInvitation()

    /** The same, locked until the transaction ends, so two captures through one link go one after the other. */
    fun findByTokenForUpdate(tokenHash: String): Invitation? =
        dsl
            .selectFrom(INVITATION)
            .where(INVITATION.TOKEN_HASH.eq(tokenHash))
            .forUpdate()
            .fetchOne()
            ?.toInvitation()

    /** Closes [patient]'s open invitation, if one was issued by [at], as [reason]. */
    fun closeOpen(
        patient: PatientId,
        at: Instant,
        reason: InvitationEnd,
    ) {
        dsl
            .update(INVITATION)
            .set(INVITATION.CLOSED_AT, at.atUtc())
            .set(INVITATION.CLOSED_REASON, reason.code)
            .where(INVITATION.PATIENT_ID.eq(patient.value), INVITATION.CLOSED_AT.isNull, INVITATION.ISSUED_AT.le(at.atUtc()))
            .execute()
    }

    fun close(
        id: UUID,
        at: Instant,
        reason: InvitationEnd,
    ) {
        dsl
            .update(INVITATION)
            .set(INVITATION.CLOSED_AT, at.atUtc())
            .set(INVITATION.CLOSED_REASON, reason.code)
            .where(INVITATION.ID.eq(id), INVITATION.CLOSED_AT.isNull)
            .execute()
    }

    private fun InvitationRecord.toInvitation(): Invitation =
        Invitation(
            id = id,
            patientId = PatientId(patientId),
            channel = InvitationChannel.fromCode(channel),
            sentTo = mobile?.let { SentLink(it, checkNotNull(relationship), MessageChannel.fromCode(checkNotNull(messageChannel))) },
            issuedAt = issuedAt.toInstant(),
            issuedBy = issuedBy,
            expiresAt = expiresAt.toInstant(),
            closedAt = closedAt?.toInstant(),
            closedReason = closedReason?.let(InvitationEnd::fromCode),
        )

    private companion object {
        const val RETENTION_CLASS = "consent.invitation"
    }
}
