package com.labos.platform.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.TenantToken
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.db.DeviceShiftRepository
import com.labos.platform.internal.db.SharedDeviceRepository
import com.labos.platform.internal.db.SiteRepository
import com.labos.platform.internal.db.jooq.tables.records.SharedDeviceRecord
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** A shared PC, as the lab admin's list shows it. */
internal data class SharedDeviceDetails(
    val id: UUID,
    val name: String,
    val siteId: SiteId,
    val enrolledAt: Instant,
    val retiredAt: Instant?,
    val openShifts: Int,
)

/** A PC just enrolled, and the token for its cookie, given only now. */
internal data class EnrolledDevice(
    val device: SharedDeviceDetails,
    val token: TenantToken,
)

internal data class SharedDeviceForm(
    val name: String,
    val siteId: SiteId,
)

/**
 * The lab admin's shared PCs (ADR-060, guide §8.3): enrolling the PC they are at, listing them,
 * and retiring one, which ends every shift on it. The PC's token is given once, for its cookie,
 * and only its hash is kept.
 */
@Service
internal class SharedDevices(
    private val policy: Policy,
    private val devices: SharedDeviceRepository,
    private val shifts: DeviceShiftRepository,
    private val sites: SiteRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun enrol(form: SharedDeviceForm): EnrolledDevice {
        allowed()
        val (name, problem) = SharedDeviceTerms.name(form.name)
        val site =
            sites.findById(form.siteId)?.takeIf { policy.allows(PlatformPermissions.MANAGE_DEVICES, form.siteId) }
                ?: throw ResourceNotFound("platform.site")
        val errors =
            listOfNotNull(
                problem?.let { FieldError("name", it) },
                FieldError("siteId", "Closed").takeIf { site.status != SiteRules.OPEN },
            )
        if (errors.isNotEmpty()) throw InvalidSharedDevice(errors)
        val token = TenantToken.issue(TenantContext.current())
        val id = Ids.new()
        devices.insert(id, form.siteId, checkNotNull(name), token.hash, clock.nowMicros(), ActorContext.current().userId)
        audit("platform.device.enrolled", id)
        return EnrolledDevice(details(found(id)), token)
    }

    /**
     * A fresh token for [id], which its enrolment gave the PC already but a retried request can't
     * carry back (ADR-060). The token before it opens nothing afterwards.
     */
    @Transactional
    fun reissue(id: UUID): TenantToken {
        allowed()
        val device = found(id).takeIf { it.retiredAt == null } ?: throw ResourceNotFound("platform.shared-device")
        val token = TenantToken.issue(TenantContext.current())
        devices.replaceToken(device.id, token.hash)
        audit("platform.device.reissued", device.id)
        return token
    }

    @Transactional(readOnly = true)
    fun inUse(): List<SharedDeviceDetails> {
        allowed()
        val listed = devices.inUse().filter { policy.allows(PlatformPermissions.MANAGE_DEVICES, SiteId(it.siteId)) }
        val counts = shifts.openCounts(listed.map { it.id }, clock.nowMicros())
        return listed.map { details(it, counts[it.id] ?: 0) }
    }

    /** Retires [id] and ends every shift on it. A retired PC stays as it is. */
    @Transactional
    fun retire(id: UUID): SharedDeviceDetails {
        allowed()
        val device = found(id)
        if (device.retiredAt == null) {
            val now = clock.nowMicros()
            devices.retire(device.id, now, ActorContext.current().userId)
            shifts.endAllAt(device.id, now)
            audit("platform.device.retired", device.id)
        }
        return details(found(id))
    }

    private fun allowed() = policy.require(PlatformPermissions.MANAGE_DEVICES, Purpose.STATUTORY)

    private fun found(id: UUID): SharedDeviceRecord =
        devices.find(id)?.takeIf { policy.allows(PlatformPermissions.MANAGE_DEVICES, SiteId(it.siteId)) }
            ?: throw ResourceNotFound("platform.shared-device")

    private fun details(
        device: SharedDeviceRecord,
        openShifts: Int = if (device.retiredAt == null) shifts.openCounts(listOf(device.id), clock.nowMicros())[device.id] ?: 0 else 0,
    ) = SharedDeviceDetails(
        device.id,
        device.name,
        SiteId(device.siteId),
        device.enrolledAt.toInstant(),
        device.retiredAt?.toInstant(),
        openShifts,
    )

    private fun audit(
        action: String,
        id: UUID,
    ) = auditLog.record(AuditEntry(action, ENTITY, id, Purpose.STATUTORY))

    private companion object {
        const val ENTITY = "platform.shared-device"
    }
}
