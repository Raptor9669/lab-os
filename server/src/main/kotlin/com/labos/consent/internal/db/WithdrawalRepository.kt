package com.labos.consent.internal.db

import com.labos.consent.internal.db.jooq.Tables.CAPTURE
import com.labos.consent.internal.db.jooq.Tables.CONSENT_RECORD
import com.labos.consent.internal.db.jooq.Tables.NOTICE_VERSION
import com.labos.consent.internal.db.jooq.Tables.WITHDRAWAL
import com.labos.consent.internal.domain.ConsentEnd
import com.labos.consent.internal.domain.Withdrawal
import com.labos.consent.internal.domain.WithdrawalChannel
import com.labos.consent.internal.domain.WithdrawnConsent
import com.labos.identity.PatientId
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** The current lab's withdrawals of consent. Row-level security limits every query to that lab. */
@Repository
internal class WithdrawalRepository(
    private val dsl: DSLContext,
) {
    fun insert(withdrawal: Withdrawal) {
        dsl
            .insertInto(WITHDRAWAL)
            .set(WITHDRAWAL.ID, withdrawal.id)
            .set(WITHDRAWAL.TENANT_ID, TenantContext.current().value)
            .set(WITHDRAWAL.PATIENT_ID, withdrawal.patientId.value)
            .set(WITHDRAWAL.CHANNEL, withdrawal.channel.code)
            .set(WITHDRAWAL.WITHDRAWN_AT, withdrawal.withdrawnAt.atUtc())
            .set(WITHDRAWAL.WITHDRAWN_BY, withdrawal.withdrawnBy)
            .set(WITHDRAWAL.PRIVACY_LINK_ID, withdrawal.privacyLinkId)
            .set(WITHDRAWAL.RETENTION_CLASS, RETENTION_CLASS)
            .execute()
    }

    /** Withdrawal [id], with the purposes it ended. */
    fun find(id: UUID): Withdrawal? {
        val row = dsl.selectFrom(WITHDRAWAL).where(WITHDRAWAL.ID.eq(id)).fetchOne() ?: return null
        val purposes =
            dsl
                .select(CONSENT_RECORD.PURPOSE)
                .from(CONSENT_RECORD)
                .where(CONSENT_RECORD.ENDED_BY_WITHDRAWAL_ID.eq(id))
                .orderBy(CONSENT_RECORD.PURPOSE)
                .fetch(CONSENT_RECORD.PURPOSE)
        return Withdrawal(
            id = row.id,
            patientId = PatientId(row.patientId),
            channel = WithdrawalChannel.fromCode(row.channel),
            withdrawnAt = row.withdrawnAt.toInstant(),
            withdrawnBy = row.withdrawnBy,
            privacyLinkId = row.privacyLinkId,
            purposes = purposes.filterNotNull(),
        )
    }

    /** The consents [patient] withdrew, each with when, and the notice version it had been given under. */
    fun withdrawnConsents(patient: PatientId): List<WithdrawnConsent> =
        dsl
            .select(CONSENT_RECORD.PURPOSE, WITHDRAWAL.WITHDRAWN_AT, NOTICE_VERSION.NUMBER)
            .from(CONSENT_RECORD)
            .join(WITHDRAWAL)
            .on(WITHDRAWAL.TENANT_ID.eq(CONSENT_RECORD.TENANT_ID), WITHDRAWAL.ID.eq(CONSENT_RECORD.ENDED_BY_WITHDRAWAL_ID))
            .join(CAPTURE)
            .on(CAPTURE.TENANT_ID.eq(CONSENT_RECORD.TENANT_ID), CAPTURE.ID.eq(CONSENT_RECORD.CAPTURE_ID))
            .join(NOTICE_VERSION)
            .on(NOTICE_VERSION.TENANT_ID.eq(CAPTURE.TENANT_ID), NOTICE_VERSION.ID.eq(CAPTURE.NOTICE_VERSION_ID))
            .where(CONSENT_RECORD.PATIENT_ID.eq(patient.value))
            .fetch { (purpose, at, number) -> WithdrawnConsent(purpose, at.toInstant(), number) }

    /**
     * The consents [records], the other records of one person, gave and then withdrew or left
     * unticked when asked again: either way the person said no there.
     */
    fun withdrawnOnOthers(records: Collection<PatientId>): List<WithdrawnConsent> =
        if (records.isEmpty()) {
            emptyList()
        } else {
            dsl
                .select(CONSENT_RECORD.PURPOSE, CONSENT_RECORD.ENDED_AT, NOTICE_VERSION.NUMBER)
                .from(CONSENT_RECORD)
                .join(CAPTURE)
                .on(CAPTURE.TENANT_ID.eq(CONSENT_RECORD.TENANT_ID), CAPTURE.ID.eq(CONSENT_RECORD.CAPTURE_ID))
                .join(NOTICE_VERSION)
                .on(NOTICE_VERSION.TENANT_ID.eq(CAPTURE.TENANT_ID), NOTICE_VERSION.ID.eq(CAPTURE.NOTICE_VERSION_ID))
                .where(CONSENT_RECORD.PATIENT_ID.`in`(records.map { it.value }))
                .and(CONSENT_RECORD.ENDED_REASON.eq(ConsentEnd.WITHDRAWN.code))
                .fetch { (purpose, at, number) ->
                    WithdrawnConsent(purpose, checkNotNull(at).toInstant(), number, onOtherRecord = true)
                }
        }

    private companion object {
        const val RETENTION_CLASS = "consent.withdrawal"
    }
}
