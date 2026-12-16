package com.labos.reporting.internal.signing

import org.bouncycastle.asn1.x509.CertificatePolicies
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import java.security.cert.CertPathBuilder
import java.security.cert.CertPathBuilderException
import java.security.cert.CertPathValidator
import java.security.cert.CertPathValidatorException
import java.security.cert.CertStore
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateFactory
import java.security.cert.CertificateNotYetValidException
import java.security.cert.CollectionCertStoreParameters
import java.security.cert.PKIXBuilderParameters
import java.security.cert.PKIXCertPathBuilderResult
import java.security.cert.PKIXParameters
import java.security.cert.PKIXReason
import java.security.cert.PKIXRevocationChecker
import java.security.cert.TrustAnchor
import java.security.cert.X509CertSelector
import java.security.cert.X509Certificate
import java.text.Normalizer
import java.time.Instant
import java.util.Date
import java.util.Locale
import javax.naming.ldap.LdapName

/** Why a signatory's certificate can't sign reports (ADR-048). */
enum class CertificateProblem(
    val code: String,
) {
    /** Its validity has ended, or hasn't begun. */
    NOT_VALID_NOW("not_valid_now"),

    /** It doesn't chain to a root the deployment trusts: the CCA's, in production. */
    UNTRUSTED("untrusted"),

    /** Its CA has revoked it, or one above it. */
    REVOKED("revoked"),

    /** Its CA's revocation list couldn't be had, so whether it is revoked isn't known. */
    REVOCATION_UNKNOWN("revocation_unknown"),

    /** It doesn't hold an accepted policy, Class 3, through its whole chain. */
    POLICY_NOT_ACCEPTED("policy_not_accepted"),

    /** It is a CA's, or its key isn't for digital signatures. */
    NOT_FOR_SIGNING("not_for_signing"),

    /** It is an organisation's document signer certificate, not a person's. */
    DOCUMENT_SIGNER("document_signer"),

    /** Its name isn't the name the staff registry records for the signatory. */
    NAME_MISMATCH("name_mismatch"),
}

/** A certificate that passed: its path from the signatory up to, not including, the trusted root. */
data class CheckedCertificate(
    val chain: List<X509Certificate>,
) {
    val certificate: X509Certificate get() = chain.first()
}

/**
 * Whether a certificate may sign a signatory's reports (implementation guide §10.4, ADR-048), as
 * the CCA's Interoperability Guidelines (CCA-IOG v4.1, Annexure IV) ask of applications: an RFC
 * 5280 path to a trusted root at [at], none of it revoked by its CA's CRL, an accepted policy
 * through the whole path, a key for digital signatures, and the person's name.
 */
class CertificateChecks(
    private val pki: SigningPki,
    private val acceptedPolicies: Set<String>,
) {
    /** What stops [chain]'s first certificate signing for [registeredName] at [at], or the path that passed. */
    fun check(
        chain: List<X509Certificate>,
        registeredName: String,
        at: Instant,
    ): Result {
        require(chain.isNotEmpty()) { "A chain starts with the signatory's certificate" }
        val certificate = chain.first()
        val problem =
            validity(certificate, at)
                ?: purpose(certificate)
                ?: CertificateProblem.NAME_MISMATCH.takeUnless { sameName(commonName(certificate), registeredName) }
        if (problem != null) return Result.Refused(problem)
        val path = build(chain, at) ?: return Result.Refused(CertificateProblem.UNTRUSTED)
        return validate(path, at)?.let { Result.Refused(it) } ?: Result.Passed(CheckedCertificate(path.chain))
    }

    sealed interface Result {
        data class Passed(
            val certificate: CheckedCertificate,
        ) : Result

        data class Refused(
            val problem: CertificateProblem,
        ) : Result
    }

    private class Path(
        val chain: List<X509Certificate>,
        val anchor: X509Certificate,
    )

    private val anchors: Set<TrustAnchor> get() = pki.trustAnchors.map { TrustAnchor(it, null) }.toSet()

    private fun validity(
        certificate: X509Certificate,
        at: Instant,
    ): CertificateProblem? =
        try {
            certificate.checkValidity(Date.from(at))
            null
        } catch (_: CertificateExpiredException) {
            CertificateProblem.NOT_VALID_NOW
        } catch (_: CertificateNotYetValidException) {
            CertificateProblem.NOT_VALID_NOW
        }

    /** CCA-IOG v4.1, Key Usage: an end entity's signing key asserts digitalSignature, never keyCertSign or cRLSign. */
    private fun purpose(certificate: X509Certificate): CertificateProblem? {
        val usage = certificate.keyUsage
        return when {
            certificate.basicConstraints >= 0 -> CertificateProblem.NOT_FOR_SIGNING
            usage == null || !usage[DIGITAL_SIGNATURE] || usage[KEY_CERT_SIGN] || usage[CRL_SIGN] -> CertificateProblem.NOT_FOR_SIGNING
            DOCUMENT_SIGNER_POLICY in policiesOf(certificate) -> CertificateProblem.DOCUMENT_SIGNER
            else -> null
        }
    }

    /** A path from [chain]'s certificate to a trusted root, through the CAs it brings or the deployment knows. */
    private fun build(
        chain: List<X509Certificate>,
        at: Instant,
    ): Path? {
        val parameters =
            PKIXBuilderParameters(anchors, X509CertSelector().apply { certificate = chain.first() }).apply {
                addCertStore(CertStore.getInstance("Collection", CollectionCertStoreParameters(chain + pki.intermediates)))
                isRevocationEnabled = false
                date = Date.from(at)
            }
        return try {
            val result = CertPathBuilder.getInstance(PKIX).build(parameters) as PKIXCertPathBuilderResult
            Path(result.certPath.certificates.map { it as X509Certificate }, result.trustAnchor.trustedCert)
        } catch (_: CertPathBuilderException) {
            null
        }
    }

    /** RFC 5280 validation of [path] at [at], with each CA's current CRL and the accepted policies required throughout. */
    private fun validate(
        path: Path,
        at: Instant,
    ): CertificateProblem? {
        val issuers = path.chain.drop(1) + path.anchor
        val crls = path.chain.zip(issuers).mapNotNull { (certificate, issuer) -> pki.crl(certificate, issuer) }
        val validator = CertPathValidator.getInstance(PKIX)
        val revocation =
            (validator.revocationChecker as PKIXRevocationChecker).apply {
                options = setOf(PKIXRevocationChecker.Option.PREFER_CRLS, PKIXRevocationChecker.Option.NO_FALLBACK)
            }
        val parameters =
            PKIXParameters(anchors).apply {
                addCertStore(CertStore.getInstance("Collection", CollectionCertStoreParameters(crls)))
                addCertPathChecker(revocation)
                date = Date.from(at)
                initialPolicies = acceptedPolicies
                isExplicitPolicyRequired = true
            }
        return try {
            validator.validate(CertificateFactory.getInstance("X.509").generateCertPath(path.chain), parameters)
            null
        } catch (e: CertPathValidatorException) {
            when (e.reason) {
                CertPathValidatorException.BasicReason.REVOKED -> {
                    CertificateProblem.REVOKED
                }

                CertPathValidatorException.BasicReason.UNDETERMINED_REVOCATION_STATUS -> {
                    CertificateProblem.REVOCATION_UNKNOWN
                }

                CertPathValidatorException.BasicReason.EXPIRED, CertPathValidatorException.BasicReason.NOT_YET_VALID -> {
                    CertificateProblem.NOT_VALID_NOW
                }

                PKIXReason.INVALID_POLICY -> {
                    CertificateProblem.POLICY_NOT_ACCEPTED
                }

                else -> {
                    CertificateProblem.UNTRUSTED
                }
            }
        }
    }

    companion object {
        private const val PKIX = "PKIX"
        private const val DIGITAL_SIGNATURE = 0
        private const val KEY_CERT_SIGN = 5
        private const val CRL_SIGN = 6

        /** id-document signer, CCA X.509 Certificate Policy for India PKI v1.10 §1.2: an organisation's, not a person's. */
        const val DOCUMENT_SIGNER_POLICY = "2.16.356.100.10.1"

        /** Titles a council's register may put before a name, which a certificate's name doesn't carry. */
        private val TITLES = setOf("DR")
        private val NOT_A_LETTER = Regex("[^\\p{L}]+")

        /** The policy OIDs [certificate] asserts. */
        fun policiesOf(certificate: X509Certificate): Set<String> =
            certificate.getExtensionValue(Extension.certificatePolicies.id)?.let { value ->
                CertificatePolicies
                    .getInstance(JcaX509ExtensionUtils.parseExtensionValue(value))
                    .policyInformation
                    .map { it.policyIdentifier.id }
                    .toSet()
            }.orEmpty()

        /** The Common Name of [certificate]'s subject: the person's name as in their CA's records (CCA-IOG v4.1, Annexure I). */
        fun commonName(certificate: X509Certificate): String =
            LdapName(certificate.subjectX500Principal.name)
                .rdns
                .lastOrNull { it.type.equals("CN", ignoreCase = true) }
                ?.value
                ?.toString()
                .orEmpty()

        /**
         * Whether a certificate's name and a registered name are one person's: the same words, in
         * any order and letter case, ignoring punctuation and a leading title such as "Dr". CAs
         * often put the surname first; initials must match as initials.
         */
        fun sameName(
            certificateName: String,
            registeredName: String,
        ): Boolean {
            fun words(name: String): List<String> {
                val all =
                    Normalizer
                        .normalize(name, Normalizer.Form.NFKC)
                        .uppercase(Locale.ROOT)
                        .split(NOT_A_LETTER)
                        .filter { it.isNotEmpty() }
                return all.dropWhile { it in TITLES }.sorted()
            }
            val words = words(certificateName)
            return words.isNotEmpty() && words == words(registeredName)
        }
    }
}
