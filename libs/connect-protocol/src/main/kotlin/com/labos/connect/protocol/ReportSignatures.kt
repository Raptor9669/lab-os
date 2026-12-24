package com.labos.connect.protocol

import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.ASN1Set
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.CMSAlgorithmProtection
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import java.io.IOException
import java.security.MessageDigest
import java.security.cert.X509Certificate

/**
 * What a [SignRequest] may ask a token to sign (ADR-108): what PAdES signs of a PDF, and nothing
 * else. That is the DER set of a CMS signature's signed attributes, holding the type and SHA-256
 * digest of the PDF signed, the certificate that signs it, and usually the algorithms used. A
 * token's key is the signatory's own, good for any document, sign-in or certificate request, so the
 * signing helper checks each item before it asks for the PIN, whoever sent it.
 */
object ReportSignatures {
    private const val SHA256_BYTES = 32

    /** The signed attributes every PAdES baseline signature has. */
    private val REQUIRED: Set<ASN1ObjectIdentifier> =
        setOf(CMSAttributes.contentType, CMSAttributes.messageDigest, PKCSObjectIdentifiers.id_aa_signingCertificateV2)

    /** Those it may have: the algorithms used, so none can be swapped for a weaker one (RFC 6211). */
    private val ALLOWED: Set<ASN1ObjectIdentifier> = REQUIRED + CMSAttributes.cmsAlgorithmProtect

    /** Whether [data] is what PAdES signs of a PDF, to be signed with [certificate]'s key. */
    fun isToBeSigned(
        data: ByteArray,
        certificate: X509Certificate,
    ): Boolean =
        try {
            val values = attributes(data)
            values != null && signsAPdf(values) && usesSha256(values) && namesOnly(certificate, values)
        } catch (_: IOException) {
            false
        } catch (_: IllegalArgumentException) {
            // Bouncy Castle's answer to ASN.1 of another shape.
            false
        }

    /** The value of each attribute in [data], or null when it isn't a set in DER of the attributes a PDF's signature has, once each. */
    private fun attributes(data: ByteArray): Map<ASN1ObjectIdentifier, ASN1Primitive>? {
        val set = ASN1Primitive.fromByteArray(data) as? ASN1Set ?: return null
        // Only DER has one reading, so what is checked here is what a relying party will read.
        if (!set.getEncoded(ASN1Encoding.DER).contentEquals(data)) return null
        val attributes = set.map(Attribute::getInstance)
        if (attributes.any { it.attrValues.size() != 1 }) return null
        return attributes
            .associate { it.attrType to it.attrValues.getObjectAt(0).toASN1Primitive() }
            .takeIf { it.size == attributes.size && it.keys.containsAll(REQUIRED) && ALLOWED.containsAll(it.keys) }
    }

    private fun signsAPdf(values: Map<ASN1ObjectIdentifier, ASN1Primitive>): Boolean =
        values[CMSAttributes.contentType] == CMSObjectIdentifiers.data &&
            ASN1OctetString.getInstance(values[CMSAttributes.messageDigest]).octets.size == SHA256_BYTES

    private fun usesSha256(values: Map<ASN1ObjectIdentifier, ASN1Primitive>): Boolean {
        val algorithms = values[CMSAttributes.cmsAlgorithmProtect] ?: return true
        return CMSAlgorithmProtection.getInstance(algorithms).digestAlgorithm.algorithm == NISTObjectIdentifiers.id_sha256
    }

    private fun namesOnly(
        certificate: X509Certificate,
        values: Map<ASN1ObjectIdentifier, ASN1Primitive>,
    ): Boolean {
        val named = SigningCertificateV2.getInstance(values[PKCSObjectIdentifiers.id_aa_signingCertificateV2]).certs.singleOrNull()
        return named != null &&
            named.hashAlgorithm.algorithm == NISTObjectIdentifiers.id_sha256 &&
            named.certHash.contentEquals(MessageDigest.getInstance("SHA-256").digest(certificate.encoded))
    }
}
