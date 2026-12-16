package com.labos.connect.internal.db

import com.labos.connect.internal.db.jooq.Tables.DEVICE
import com.labos.connect.internal.db.jooq.Tables.PAIRING
import com.labos.connect.internal.db.jooq.tables.records.DeviceRecord
import com.labos.connect.internal.db.jooq.tables.records.PairingRecord
import com.labos.connect.internal.domain.DeviceStatus
import com.labos.connect.internal.domain.Pairing
import com.labos.connect.internal.domain.SigningHelper
import com.labos.connect.protocol.DeviceKind
import com.labos.platform.DeviceId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's signing helpers (ADR-049): devices of their own kind, each a signatory's. */
@Repository
internal class SigningHelperRepository(
    private val dsl: DSLContext,
) {
    fun insert(helper: SigningHelper) {
        dsl
            .insertInto(DEVICE)
            .set(DEVICE.ID, helper.id.value)
            .set(DEVICE.TENANT_ID, TenantContext.current().value)
            .set(DEVICE.USER_ID, helper.userId.value)
            .set(DEVICE.KIND, DeviceKind.SIGNING_HELPER.code)
            .set(DEVICE.NAME, helper.name)
            .set(DEVICE.STATUS, helper.status.code)
            .set(DEVICE.ENROLLED_AT, helper.pairedAt.atUtc())
            .set(DEVICE.ENROLLED_BY, helper.userId.value)
            .execute()
    }

    fun find(id: DeviceId): SigningHelper? = dsl.selectFrom(DEVICE).where(DEVICE.ID.eq(id.value), IS_HELPER).fetchOne()?.let(::toHelper)

    /** [id], held still until the transaction ends. */
    fun lockAndFind(id: DeviceId): SigningHelper? =
        dsl
            .selectFrom(DEVICE)
            .where(DEVICE.ID.eq(id.value), IS_HELPER)
            .forUpdate()
            .fetchOne()
            ?.let(::toHelper)

    /** [user]'s helpers, newest first. */
    fun of(user: UserId): List<SigningHelper> =
        dsl
            .selectFrom(DEVICE)
            .where(IS_HELPER, DEVICE.USER_ID.eq(user.value))
            .orderBy(DEVICE.ENROLLED_AT.desc(), DEVICE.ID)
            .fetch()
            .map(::toHelper)

    /** Every helper of the lab, newest first. */
    fun all(): List<SigningHelper> =
        dsl
            .selectFrom(DEVICE)
            .where(IS_HELPER)
            .orderBy(DEVICE.ENROLLED_AT.desc(), DEVICE.ID)
            .fetch()
            .map(::toHelper)

    /** [user]'s active helper seen most recently, if it was seen after [since]. */
    fun connected(
        user: UserId,
        since: Instant,
    ): SigningHelper? =
        dsl
            .selectFrom(DEVICE)
            .where(
                IS_HELPER,
                DEVICE.USER_ID.eq(user.value),
                DEVICE.STATUS.eq(DeviceStatus.ACTIVE.code),
                DEVICE.LAST_SEEN_AT.gt(since.atUtc()),
            ).orderBy(DEVICE.LAST_SEEN_AT.desc(), DEVICE.ID)
            .limit(1)
            .fetchOne()
            ?.let(::toHelper)

    private fun toHelper(record: DeviceRecord): SigningHelper =
        SigningHelper(
            id = DeviceId(record.id),
            userId = UserId(checkNotNull(record.userId) { "A signing helper has its signatory" }),
            name = record.name,
            status = DeviceStatus.fromCode(record.status),
            pairedAt = record.enrolledAt.toInstant(),
            revokedAt = record.revokedAt?.toInstant(),
            revokedBy = record.revokedBy?.let(::UserId),
            helperVersion = record.agentVersion,
            lastSeenAt = record.lastSeenAt?.toInstant(),
            address = record.address,
        )

    private companion object {
        val IS_HELPER = DEVICE.KIND.eq(DeviceKind.SIGNING_HELPER.code)
    }
}

/** The current lab's pairing requests, found by ID or by the hash of their code. */
@Repository
internal class PairingRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        pairing: Pairing,
        codeHash: String,
    ) {
        dsl
            .insertInto(PAIRING)
            .set(PAIRING.ID, pairing.id)
            .set(PAIRING.TENANT_ID, TenantContext.current().value)
            .set(PAIRING.CODE_HASH, codeHash)
            .set(PAIRING.CSR, pairing.csr)
            .set(PAIRING.CREATED_AT, pairing.createdAt.atUtc())
            .set(PAIRING.EXPIRES_AT, pairing.expiresAt.atUtc())
            .execute()
    }

    fun find(id: UUID): Pairing? = dsl.selectFrom(PAIRING).where(PAIRING.ID.eq(id)).fetchOne()?.let(::toPairing)

    /** The pairing whose code has [hash], held still until the transaction ends, when it is unpaired and open at [now]. */
    fun lockOpen(
        hash: String,
        now: Instant,
    ): Pairing? =
        dsl
            .selectFrom(PAIRING)
            .where(PAIRING.CODE_HASH.eq(hash), PAIRING.PAIRED_AT.isNull, PAIRING.EXPIRES_AT.gt(now.atUtc()))
            .forUpdate()
            .fetchOne()
            ?.let(::toPairing)

    fun paired(
        id: UUID,
        by: UserId,
        device: DeviceId,
        certificate: String,
        at: Instant,
    ) {
        dsl
            .update(PAIRING)
            .set(PAIRING.PAIRED_AT, at.atUtc())
            .set(PAIRING.PAIRED_BY, by.value)
            .set(PAIRING.DEVICE_ID, device.value)
            .set(PAIRING.CERTIFICATE, certificate)
            .where(PAIRING.ID.eq(id), PAIRING.PAIRED_AT.isNull)
            .execute()
    }

    private fun toPairing(record: PairingRecord): Pairing =
        Pairing(
            id = record.id,
            csr = record.csr,
            createdAt = record.createdAt.toInstant(),
            expiresAt = record.expiresAt.toInstant(),
            pairedAt = record.pairedAt?.toInstant(),
            pairedBy = record.pairedBy?.let(::UserId),
            deviceId = record.deviceId?.let(::DeviceId),
            certificate = record.certificate,
        )
}
