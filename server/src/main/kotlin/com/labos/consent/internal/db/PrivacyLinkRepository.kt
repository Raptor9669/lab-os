package com.labos.consent.internal.db

import com.labos.consent.internal.db.jooq.Tables.PRIVACY_LINK
import com.labos.consent.internal.db.jooq.tables.records.PrivacyLinkRecord
import com.labos.consent.internal.domain.PrivacyLink
import com.labos.identity.PatientId
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant

/** The current lab's links to patients' privacy pages. Row-level security limits every query to that lab. */
@Repository
internal class PrivacyLinkRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        link: PrivacyLink,
        tokenHash: String,
    ) {
        dsl
            .insertInto(PRIVACY_LINK)
            .set(PRIVACY_LINK.ID, link.id)
            .set(PRIVACY_LINK.TENANT_ID, TenantContext.current().value)
            .set(PRIVACY_LINK.PATIENT_ID, link.patientId.value)
            .set(PRIVACY_LINK.TOKEN_HASH, tokenHash)
            .set(PRIVACY_LINK.ISSUED_AT, link.issuedAt.atUtc())
            .set(PRIVACY_LINK.EXPIRES_AT, link.expiresAt.atUtc())
            .set(PRIVACY_LINK.RETENTION_CLASS, RETENTION_CLASS)
            .execute()
    }

    /** The link whose token hashes to [tokenHash]. */
    fun findByToken(tokenHash: String): PrivacyLink? =
        dsl
            .selectFrom(PRIVACY_LINK)
            .where(PRIVACY_LINK.TOKEN_HASH.eq(tokenHash))
            .fetchOne()
            ?.toLink()

    /** Closes every link to [patient]'s privacy page made up to [at]. */
    fun closeAll(
        patient: PatientId,
        at: Instant,
    ) {
        dsl
            .update(PRIVACY_LINK)
            .set(PRIVACY_LINK.CLOSED_AT, at.atUtc())
            .where(PRIVACY_LINK.PATIENT_ID.eq(patient.value), PRIVACY_LINK.CLOSED_AT.isNull, PRIVACY_LINK.ISSUED_AT.le(at.atUtc()))
            .execute()
    }

    private fun PrivacyLinkRecord.toLink(): PrivacyLink =
        PrivacyLink(
            id = id,
            patientId = PatientId(patientId),
            issuedAt = issuedAt.toInstant(),
            expiresAt = expiresAt.toInstant(),
            closedAt = closedAt?.toInstant(),
        )

    private companion object {
        const val RETENTION_CLASS = "consent.privacy-link"
    }
}
