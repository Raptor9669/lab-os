package com.labos.connect.internal.app

import com.labos.connect.events.DeviceEnrolled
import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.ca.CertificateRequests
import com.labos.connect.internal.ca.DeviceCertificateAuthority
import com.labos.connect.internal.ca.DeviceSubject
import com.labos.connect.internal.ca.Pem
import com.labos.connect.internal.ca.serial
import com.labos.connect.internal.db.DeviceRepository
import com.labos.connect.internal.db.EnrolmentCodeRepository
import com.labos.connect.internal.domain.Device
import com.labos.connect.internal.domain.DeviceStatus
import com.labos.connect.internal.domain.EnrolmentCode
import com.labos.connect.internal.domain.EnrolmentRefused
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.DeviceId
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.RateLimit
import com.labos.platform.RateLimits
import com.labos.platform.Sites
import com.labos.platform.TenantContext
import com.labos.platform.TenantStatus
import com.labos.platform.Tenants
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.security.PublicKey
import java.time.Clock

/** A device the lab now has, and the certificate it connects with. */
data class Enrolled(
    val deviceId: DeviceId,
    /** The device's certificate, then the device CA's, in PEM. */
    val certificate: String,
)

/**
 * Enrols a device with the lab admin's one-time code (REQ-CONN-001, guide §11.2, ADR-042). The
 * request names its lab, so the lab is set before the first query and the code is found under
 * row-level security. The code is the credential, so there is no staff permission to check: an
 * unknown, used or expired code, or a lab that isn't active, is refused the same way, and
 * attempts are rate-limited for each lab and address. The device acts for itself from here on.
 */
@Service
internal class EnrolDevice(
    private val tenants: Tenants,
    private val sites: Sites,
    private val codes: EnrolmentCodeRepository,
    private val devices: DeviceRepository,
    private val authority: DeviceCertificateAuthority,
    private val rateLimits: RateLimits,
    private val properties: ConnectProperties,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)
    private val attempts =
        RateLimit("connect.enrolment", properties.enrolment.attemptsPerLab, properties.enrolment.attemptPeriod)

    fun enrol(
        lab: String,
        code: String,
        certificateRequest: String,
        from: String,
    ): Enrolled {
        rateLimits.take(attempts, "${lab.lowercase()}:$from")
        val publicKey = CertificateRequests.publicKeyOf(certificateRequest)
        val entered = EnrolmentCode.parse(code) ?: throw EnrolmentRefused()
        val tenant = tenants.findBySlug(lab.lowercase())?.takeIf { it.status == TenantStatus.ACTIVE } ?: throw EnrolmentRefused()
        val deviceId = DeviceId(Ids.new())
        return TenantContext.runAs(tenant.id) {
            ActorContext.runAs(Actor.device(deviceId)) {
                checkNotNull(transactions.execute { enrolWith(entered, deviceId, publicKey) })
            }
        }
    }

    private fun enrolWith(
        code: EnrolmentCode,
        deviceId: DeviceId,
        publicKey: PublicKey,
    ): Enrolled {
        val now = clock.nowMicros()
        val open = codes.lockOpen(code.hash, now) ?: throw EnrolmentRefused()
        if (sites.find(open.siteId)?.open != true) throw EnrolmentRefused()
        val device =
            Device(
                id = deviceId,
                siteId = open.siteId,
                name = open.deviceName,
                status = DeviceStatus.ACTIVE,
                enrolledAt = now,
                enrolledBy = open.createdBy,
            )
        devices.insert(device)
        codes.markUsed(open.id, device.id, now)
        val expiresAt = now + properties.certificates.lifetime
        val certificate = authority.issue(publicKey, DeviceSubject(TenantContext.current(), device.id), now, expiresAt)
        devices.insertCertificate(device.id, certificate.serial(), now, expiresAt)
        ActorContext.runAs(Actor.device(device.id, device.siteId)) {
            auditLog.record(
                AuditEntry(
                    "connect.device.enrolled",
                    ENTITY,
                    device.id.value,
                    Purpose.CARE,
                    detail =
                        mapOf(
                            "site" to device.siteId.value,
                            "enrolmentCode" to open.id,
                            "enrolmentCodeBy" to open.createdBy.value,
                            "certificate" to certificate.serial(),
                        ),
                ),
            )
        }
        events.publishEvent(DeviceEnrolled(Ids.new(), TenantContext.current(), now, device.id, device.siteId))
        return Enrolled(device.id, Pem.write(certificate, authority.certificate))
    }

    companion object {
        const val ENTITY = "connect.device"
    }
}
