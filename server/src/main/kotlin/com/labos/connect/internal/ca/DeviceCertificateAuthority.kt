package com.labos.connect.internal.ca

import com.labos.platform.DeviceId
import com.labos.platform.TenantId
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.time.Instant

/**
 * Our device CA (implementation guide §11.2, ADR-042), which signs every Lab Connect device's
 * certificate. Development and tests use [LocalDeviceCertificateAuthority]; production signs
 * through AWS KMS, so its key never leaves KMS.
 */
interface DeviceCertificateAuthority {
    /** The CA's own certificate: what the channel's load balancer and the server trust. */
    val certificate: X509Certificate

    /** A certificate for [device]'s [publicKey], valid from [notBefore] to [notAfter], for TLS client authentication. */
    fun issue(
        publicKey: PublicKey,
        device: DeviceSubject,
        notBefore: Instant,
        notAfter: Instant,
    ): X509Certificate

    /**
     * A certificate for the server's own end of the channel, for [hostNames], when the server ends
     * TLS itself (development and tests).
     */
    fun issueServer(
        publicKey: PublicKey,
        hostNames: List<String>,
        notBefore: Instant,
        notAfter: Instant,
    ): X509Certificate
}

/** Whom a device certificate is for: its subject names the device and its lab. */
data class DeviceSubject(
    val tenantId: TenantId,
    val deviceId: DeviceId,
)

/** A certificate's serial number as the database keeps it: lower-case hex. */
fun X509Certificate.serial(): String = serialNumber.toString(HEX)

private const val HEX = 16
