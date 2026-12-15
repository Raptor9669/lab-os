package com.labos.connect.internal.db

import com.labos.connect.internal.db.jooq.Tables.ENROLMENT_CODE
import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's one-time enrolment codes, by their hashes. */
@Repository
internal class EnrolmentCodeRepository(
    private val dsl: DSLContext,
) {
    fun insert(code: OpenEnrolmentCode) {
        dsl
            .insertInto(ENROLMENT_CODE)
            .set(ENROLMENT_CODE.ID, code.id)
            .set(ENROLMENT_CODE.TENANT_ID, TenantContext.current().value)
            .set(ENROLMENT_CODE.SITE_ID, code.siteId.value)
            .set(ENROLMENT_CODE.CODE_HASH, code.hash)
            .set(ENROLMENT_CODE.DEVICE_NAME, code.deviceName)
            .set(ENROLMENT_CODE.CREATED_AT, code.createdAt.atUtc())
            .set(ENROLMENT_CODE.CREATED_BY, code.createdBy.value)
            .set(ENROLMENT_CODE.EXPIRES_AT, code.expiresAt.atUtc())
            .execute()
    }

    /** The code with [hash], held still until the transaction ends, when it is unused and open at [now]. */
    fun lockOpen(
        hash: String,
        now: Instant,
    ): OpenEnrolmentCode? =
        dsl
            .selectFrom(ENROLMENT_CODE)
            .where(ENROLMENT_CODE.CODE_HASH.eq(hash), ENROLMENT_CODE.USED_AT.isNull, ENROLMENT_CODE.EXPIRES_AT.gt(now.atUtc()))
            .forUpdate()
            .fetchOne()
            ?.let {
                OpenEnrolmentCode(
                    id = it.id,
                    siteId = SiteId(it.siteId),
                    hash = it.codeHash,
                    deviceName = it.deviceName,
                    createdAt = it.createdAt.toInstant(),
                    createdBy = UserId(it.createdBy),
                    expiresAt = it.expiresAt.toInstant(),
                )
            }

    fun markUsed(
        id: UUID,
        device: DeviceId,
        at: Instant,
    ) {
        dsl
            .update(ENROLMENT_CODE)
            .set(ENROLMENT_CODE.USED_AT, at.atUtc())
            .set(ENROLMENT_CODE.DEVICE_ID, device.value)
            .where(ENROLMENT_CODE.ID.eq(id))
            .execute()
    }
}

/** An enrolment code not used yet, as the database keeps it: by its hash. */
internal data class OpenEnrolmentCode(
    val id: UUID,
    val siteId: SiteId,
    val hash: String,
    val deviceName: String,
    val createdAt: Instant,
    val createdBy: UserId,
    val expiresAt: Instant,
)
