package com.labos.connect.internal.ca

import com.labos.platform.DeviceId
import com.labos.platform.TenantId
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import java.security.GeneralSecurityException
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Date
import java.util.UUID

/**
 * Checks the certificate a device presents (ADR-042): signed by the device CA, within its dates,
 * not a CA's, and naming a device. Whether the device may still connect is the database's to say.
 */
class DeviceCertificates(
    private val authority: DeviceCertificateAuthority,
) {
    /** Whom [certificate] is for, or null when the device CA didn't sign it, it is out of its dates, or it isn't a device's. */
    fun subjectOf(
        certificate: X509Certificate,
        now: Instant,
    ): DeviceSubject? {
        val valid =
            try {
                certificate.verify(authority.certificate.publicKey)
                certificate.checkValidity(Date.from(now))
                true
            } catch (_: GeneralSecurityException) {
                false
            }
        if (!valid || certificate.basicConstraints != NOT_A_CA) return null
        val name = X500Name.getInstance(certificate.subjectX500Principal.encoded)
        if (value(name, BCStyle.O) != SigningCertificateAuthority.DEVICE_ORGANISATION) return null
        val tenant = value(name, BCStyle.OU)?.let(::uuid) ?: return null
        val device = value(name, BCStyle.CN)?.let(::uuid) ?: return null
        return DeviceSubject(TenantId(tenant), DeviceId(device))
    }

    private fun value(
        name: X500Name,
        attribute: ASN1ObjectIdentifier,
    ): String? = name.getRDNs(attribute).singleOrNull()?.first?.value?.let(IETFUtils::valueToString)

    private fun uuid(value: String): UUID? =
        try {
            UUID.fromString(value)
        } catch (_: IllegalArgumentException) {
            null
        }

    private companion object {
        /** What [X509Certificate.getBasicConstraints] says of a certificate that isn't a CA's. */
        const val NOT_A_CA = -1
    }
}
