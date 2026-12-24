package com.labos.connect.protocol

import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.CMSAlgorithmProtection
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.ess.ESSCertIDv2
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.UUID

/** What a token is asked to sign for a report, without a report: the signed attributes PAdES makes of a PDF. */
object TestReports {
    /** The signed attributes of a document no other call gives, for [certificate] to sign. */
    fun toBeSigned(certificate: X509Certificate): ByteArray = encoded(attributes(certificate))

    /** Each of those attributes, for a test to change one. */
    fun attributes(certificate: X509Certificate): Map<ASN1ObjectIdentifier, ASN1Encodable> =
        mapOf(
            CMSAttributes.contentType to CMSObjectIdentifiers.data,
            CMSAttributes.messageDigest to DEROctetString(sha256(UUID.randomUUID().toString().toByteArray())),
            PKCSObjectIdentifiers.id_aa_signingCertificateV2 to SigningCertificateV2(ESSCertIDv2(sha256(certificate.encoded))),
            CMSAttributes.cmsAlgorithmProtect to algorithms(NISTObjectIdentifiers.id_sha256),
        )

    /** The algorithms attribute of a signature whose digest is [digest]'s. */
    fun algorithms(digest: ASN1ObjectIdentifier): ASN1Encodable =
        CMSAlgorithmProtection(
            AlgorithmIdentifier(digest),
            CMSAlgorithmProtection.SIGNATURE,
            AlgorithmIdentifier(PKCSObjectIdentifiers.sha256WithRSAEncryption),
        )

    /** [attributes] as a CMS signature signs them. */
    fun encoded(attributes: Map<ASN1ObjectIdentifier, ASN1Encodable>): ByteArray =
        DERSet(attributes.map { (type, value) -> Attribute(type, DERSet(value)) }.toTypedArray()).getEncoded(ASN1Encoding.DER)

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
}
