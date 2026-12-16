package com.labos.connect.internal.db

import com.labos.connect.internal.db.jooq.Tables.DEVICE
import com.labos.connect.internal.db.jooq.Tables.DEVICE_CERTIFICATE
import com.labos.connect.internal.db.jooq.tables.records.DeviceRecord
import com.labos.connect.internal.domain.ChannelDevice
import com.labos.connect.internal.domain.Device
import com.labos.connect.internal.domain.DeviceStatus
import com.labos.connect.protocol.DeviceKind
import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Duration
import java.time.Instant

/**
 * The current lab's devices, and the certificates the device CA issued them. [find], [all] and the
 * rest that give a [Device] give agents only; signing helpers are [SigningHelperRepository]'s.
 */
@Repository
internal class DeviceRepository(
    private val dsl: DSLContext,
) {
    fun insert(device: Device) {
        dsl
            .insertInto(DEVICE)
            .set(DEVICE.ID, device.id.value)
            .set(DEVICE.TENANT_ID, TenantContext.current().value)
            .set(DEVICE.SITE_ID, device.siteId.value)
            .set(DEVICE.KIND, DeviceKind.AGENT.code)
            .set(DEVICE.NAME, device.name)
            .set(DEVICE.STATUS, device.status.code)
            .set(DEVICE.ENROLLED_AT, device.enrolledAt.atUtc())
            .set(DEVICE.ENROLLED_BY, device.enrolledBy.value)
            .execute()
    }

    fun find(id: DeviceId): Device? = dsl.selectFrom(DEVICE).where(DEVICE.ID.eq(id.value), IS_AGENT).fetchOne()?.let(::toDevice)

    /** [id], held still until the transaction ends. */
    fun lockAndFind(id: DeviceId): Device? =
        dsl
            .selectFrom(DEVICE)
            .where(DEVICE.ID.eq(id.value), IS_AGENT)
            .forUpdate()
            .fetchOne()
            ?.let(::toDevice)

    /** Every agent of the lab, by site and name. */
    fun all(): List<Device> =
        dsl
            .selectFrom(DEVICE)
            .where(IS_AGENT)
            .orderBy(DEVICE.SITE_ID, DSL.lower(DEVICE.NAME), DEVICE.ID)
            .fetch()
            .map(::toDevice)

    /** The device [id] of either kind, as the channel admits it. */
    fun channelDevice(id: DeviceId): ChannelDevice? =
        dsl.selectFrom(DEVICE).where(DEVICE.ID.eq(id.value)).fetchOne()?.let {
            ChannelDevice(
                id = DeviceId(it.id),
                kind = DeviceKind.fromCode(it.kind),
                status = DeviceStatus.fromCode(it.status),
                siteId = it.siteId?.let(::SiteId),
                userId = it.userId?.let(::UserId),
            )
        }

    /**
     * An active agent of [site] whose channel came from [address] at its last hello and that was
     * there after [since]: evidence that a signing helper at that address is at the site (ADR-049).
     */
    fun agentAt(
        site: SiteId,
        address: String,
        since: Instant,
    ): Device? =
        dsl
            .selectFrom(DEVICE)
            .where(
                IS_AGENT,
                DEVICE.SITE_ID.eq(site.value),
                DEVICE.STATUS.eq(DeviceStatus.ACTIVE.code),
                DEVICE.ADDRESS.eq(address),
                DEVICE.LAST_SEEN_AT.gt(since.atUtc()),
            ).orderBy(DEVICE.LAST_SEEN_AT.desc(), DEVICE.ID)
            .limit(1)
            .fetchOne()
            ?.let(::toDevice)

    fun revoke(
        id: DeviceId,
        at: Instant,
        by: UserId?,
    ) {
        dsl
            .update(DEVICE)
            .set(DEVICE.STATUS, DeviceStatus.REVOKED.code)
            .set(DEVICE.REVOKED_AT, at.atUtc())
            .set(DEVICE.REVOKED_BY, by?.value)
            .where(DEVICE.ID.eq(id.value))
            .execute()
    }

    /**
     * Records the device's hello: its version, the protocol agreed, its clock, and the [address] its
     * channel came from, written as PostgreSQL writes an inet; null when the address can't be told.
     */
    fun greeted(
        id: DeviceId,
        agentVersion: String,
        protocolVersion: Int,
        clockOffset: Duration,
        address: String?,
        at: Instant,
    ) {
        dsl
            .update(DEVICE)
            .set(DEVICE.AGENT_VERSION, agentVersion)
            .set(DEVICE.PROTOCOL_VERSION, protocolVersion)
            .set(DEVICE.CLOCK_OFFSET_MS, clockOffset.toMillis())
            .set(DEVICE.ADDRESS, address?.let(::hostOf) ?: DSL.inline(null, String::class.java))
            .set(DEVICE.LAST_SEEN_AT, at.atUtc())
            .where(DEVICE.ID.eq(id.value))
            .execute()
    }

    /** Records that the device was there [at], and says whether it may stay: null when the lab has no such device. */
    fun seen(
        id: DeviceId,
        at: Instant,
    ): DeviceStatus? =
        dsl
            .update(DEVICE)
            .set(DEVICE.LAST_SEEN_AT, at.atUtc())
            .where(DEVICE.ID.eq(id.value))
            .returning(DEVICE.STATUS)
            .fetchOne()
            ?.let { DeviceStatus.fromCode(it.status) }

    fun insertCertificate(
        device: DeviceId,
        serial: String,
        issuedAt: Instant,
        expiresAt: Instant,
    ) {
        dsl
            .insertInto(DEVICE_CERTIFICATE)
            .set(DEVICE_CERTIFICATE.SERIAL, serial)
            .set(DEVICE_CERTIFICATE.TENANT_ID, TenantContext.current().value)
            .set(DEVICE_CERTIFICATE.DEVICE_ID, device.value)
            .set(DEVICE_CERTIFICATE.ISSUED_AT, issuedAt.atUtc())
            .set(DEVICE_CERTIFICATE.EXPIRES_AT, expiresAt.atUtc())
            .execute()
    }

    /** The certificate [serial] as the CA issued it, or null when it issued [device] no such certificate. */
    fun certificate(
        device: DeviceId,
        serial: String,
    ): IssuedCertificate? =
        dsl
            .selectFrom(DEVICE_CERTIFICATE)
            .where(DEVICE_CERTIFICATE.SERIAL.eq(serial), DEVICE_CERTIFICATE.DEVICE_ID.eq(device.value))
            .fetchOne()
            ?.let { IssuedCertificate(it.serial, it.issuedAt.toInstant(), it.expiresAt.toInstant(), it.supersededAt != null) }

    /** Supersedes [device]'s certificates issued before [current], now that the device uses the newer one. */
    fun supersedeOlder(
        device: DeviceId,
        current: IssuedCertificate,
        at: Instant,
    ) {
        dsl
            .update(DEVICE_CERTIFICATE)
            .set(DEVICE_CERTIFICATE.SUPERSEDED_AT, at.atUtc())
            .where(
                DEVICE_CERTIFICATE.DEVICE_ID.eq(device.value),
                DEVICE_CERTIFICATE.SUPERSEDED_AT.isNull,
                DEVICE_CERTIFICATE.ISSUED_AT.lt(current.issuedAt.atUtc()),
            ).execute()
    }

    /** When each of [devices]' newest certificates expires. */
    fun certificateExpiries(devices: Collection<DeviceId>): Map<DeviceId, Instant> =
        dsl
            .select(DEVICE_CERTIFICATE.DEVICE_ID, DSL.max(DEVICE_CERTIFICATE.EXPIRES_AT))
            .from(DEVICE_CERTIFICATE)
            .where(DEVICE_CERTIFICATE.DEVICE_ID.`in`(devices.map { it.value }), DEVICE_CERTIFICATE.SUPERSEDED_AT.isNull)
            .groupBy(DEVICE_CERTIFICATE.DEVICE_ID)
            .fetch()
            .associate { DeviceId(it.value1()) to it.value2().toInstant() }

    private fun toDevice(record: DeviceRecord): Device =
        Device(
            id = DeviceId(record.id),
            siteId = SiteId(checkNotNull(record.siteId) { "An agent has a site" }),
            name = record.name,
            status = DeviceStatus.fromCode(record.status),
            enrolledAt = record.enrolledAt.toInstant(),
            enrolledBy = UserId(record.enrolledBy),
            revokedAt = record.revokedAt?.toInstant(),
            revokedBy = record.revokedBy?.let(::UserId),
            agentVersion = record.agentVersion,
            protocolVersion = record.protocolVersion,
            clockOffset = record.clockOffsetMs?.let(Duration::ofMillis),
            lastSeenAt = record.lastSeenAt?.toInstant(),
        )

    private companion object {
        val IS_AGENT = DEVICE.KIND.eq(DeviceKind.AGENT.code)
    }

    /** [address] as Postgres writes an inet's host, so the same address always compares equal. */
    private fun hostOf(address: String): Field<String> = DSL.field("host({0}::inet)", String::class.java, address)
}

/** A certificate the device CA issued a device, as the database keeps it. */
internal data class IssuedCertificate(
    val serial: String,
    val issuedAt: Instant,
    val expiresAt: Instant,
    val superseded: Boolean,
)
