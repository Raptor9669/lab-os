package com.labos.consent.internal.db

import com.labos.consent.internal.db.jooq.Tables.CAPTURE
import com.labos.consent.internal.db.jooq.Tables.MOBILE_CHECK
import com.labos.consent.internal.db.jooq.Tables.RIGHTS_REQUEST
import com.labos.consent.internal.domain.CodeScope
import com.labos.consent.internal.domain.MobileCheck
import com.labos.identity.PatientId
import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's one-time codes. Row-level security limits every query to that lab. */
@Repository
internal class MobileCheckRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        check: MobileCheck,
        message: MessageId,
        sentBy: UUID?,
    ) {
        check(check.scope == CodeScope.Desk || sentBy == null) { "A patient asks for a code themselves, through a link" }
        dsl
            .insertInto(MOBILE_CHECK)
            .set(MOBILE_CHECK.ID, check.id)
            .set(MOBILE_CHECK.TENANT_ID, TenantContext.current().value)
            .set(MOBILE_CHECK.PATIENT_ID, check.patientId.value)
            .set(MOBILE_CHECK.CHANNEL, check.channel.code)
            .set(MOBILE_CHECK.MOBILE, check.mobile)
            .set(MOBILE_CHECK.RELATIONSHIP, check.relationship)
            .set(MOBILE_CHECK.CODE_HASH, check.codeHash)
            .set(MOBILE_CHECK.MESSAGE_ID, message.value)
            .set(MOBILE_CHECK.SENT_AT, check.sentAt.atUtc())
            .set(MOBILE_CHECK.EXPIRES_AT, check.expiresAt.atUtc())
            .set(MOBILE_CHECK.SENT_BY, sentBy)
            .set(MOBILE_CHECK.INVITATION_ID, check.invitationId)
            .set(MOBILE_CHECK.PRIVACY_LINK_ID, check.privacyLinkId)
            .set(MOBILE_CHECK.RETENTION_CLASS, RETENTION_CLASS)
            .execute()
    }

    fun find(id: UUID): MobileCheck? = select().where(MOBILE_CHECK.ID.eq(id)).fetchOne(::toCheck)

    /** The check, locked until the transaction ends, so two attempts at once are counted one after the other. */
    fun findForUpdate(id: UUID): MobileCheck? =
        select()
            .where(MOBILE_CHECK.ID.eq(id))
            .forUpdate()
            .of(MOBILE_CHECK)
            .fetchOne(::toCheck)

    /** How many codes [patient] was sent since [since]. */
    fun countSentSince(
        patient: PatientId,
        since: Instant,
    ): Int =
        dsl.fetchCount(
            MOBILE_CHECK,
            MOBILE_CHECK.PATIENT_ID.eq(patient.value).and(MOBILE_CHECK.SENT_AT.ge(since.atUtc())),
        )

    fun recordFailedAttempt(id: UUID) {
        dsl
            .update(MOBILE_CHECK)
            .set(MOBILE_CHECK.FAILED_ATTEMPTS, MOBILE_CHECK.FAILED_ATTEMPTS.plus(1))
            .where(MOBILE_CHECK.ID.eq(id))
            .execute()
    }

    /** Records when the right code was first entered. */
    fun markVerified(
        id: UUID,
        at: Instant,
    ) {
        dsl
            .update(MOBILE_CHECK)
            .set(MOBILE_CHECK.VERIFIED_AT, at.atUtc())
            .where(MOBILE_CHECK.ID.eq(id), MOBILE_CHECK.VERIFIED_AT.isNull)
            .execute()
    }

    private fun select() =
        dsl
            .select(MOBILE_CHECK.asterisk(), USED)
            .from(MOBILE_CHECK)

    private fun toCheck(record: Record): MobileCheck =
        MobileCheck(
            id = record.get(MOBILE_CHECK.ID),
            patientId = PatientId(record.get(MOBILE_CHECK.PATIENT_ID)),
            channel = MessageChannel.fromCode(record.get(MOBILE_CHECK.CHANNEL)),
            mobile = record.get(MOBILE_CHECK.MOBILE),
            relationship = record.get(MOBILE_CHECK.RELATIONSHIP),
            codeHash = record.get(MOBILE_CHECK.CODE_HASH),
            sentAt = record.get(MOBILE_CHECK.SENT_AT).toInstant(),
            expiresAt = record.get(MOBILE_CHECK.EXPIRES_AT).toInstant(),
            failedAttempts = record.get(MOBILE_CHECK.FAILED_ATTEMPTS),
            verifiedAt = record.get(MOBILE_CHECK.VERIFIED_AT)?.toInstant(),
            used = record.get(USED),
            invitationId = record.get(MOBILE_CHECK.INVITATION_ID),
            privacyLinkId = record.get(MOBILE_CHECK.PRIVACY_LINK_ID),
        )

    private companion object {
        const val RETENTION_CLASS = "consent.mobile-check"
        val USED =
            DSL
                .field(
                    DSL
                        .exists(DSL.selectOne().from(CAPTURE).where(CAPTURE.MOBILE_CHECK_ID.eq(MOBILE_CHECK.ID)))
                        .or(DSL.exists(DSL.selectOne().from(RIGHTS_REQUEST).where(RIGHTS_REQUEST.MOBILE_CHECK_ID.eq(MOBILE_CHECK.ID)))),
                ).`as`("used")
    }
}
