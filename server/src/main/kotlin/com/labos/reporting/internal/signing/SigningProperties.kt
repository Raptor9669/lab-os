package com.labos.reporting.internal.signing

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.nio.file.Path
import java.time.Duration

/** How reports are signed and verified (implementation guide §10.4, §10.6, ADR-048), under `labos.reporting.signing`. */
@ConfigurationProperties("labos.reporting.signing")
data class SigningProperties(
    /**
     * Where trust, revocation data and timestamps come from. Deliberately without a default:
     * production must name the CCA's roots and a licensed CA's time-stamping service.
     */
    val pki: Pki,
    /**
     * The certificate policies a signatory's certificate must hold through its whole chain. Class 3
     * by default: `2.16.356.100.2.3`, id-class3 in the CCA's OID Hierarchy for India PKI (v1.0) and
     * its X.509 Certificate Policy for India PKI (v1.10, §1.2), its highest level of assurance.
     */
    val acceptedPolicies: List<String> = listOf(CLASS_3),
    /** How long a batch waits for the signatory's signatures before it lapses. */
    val batchLifetime: Duration = Duration.ofMinutes(DEFAULT_BATCH_MINUTES),
    /** How many reports one batch takes (plan §6.6: 100 in under 2 minutes). */
    val batchSize: Int = DEFAULT_BATCH_SIZE,
    /**
     * Where a report's QR code leads: the verification pages' address, such as
     * `https://verify.example.in`. A version's page is at `<this>/r/<reference>`.
     */
    val verificationUrl: URI,
) {
    init {
        require(acceptedPolicies.isNotEmpty() && acceptedPolicies.all(OID::matches)) {
            "labos.reporting.signing.accepted-policies needs one OID or more"
        }
        require(batchLifetime.isPositive) { "labos.reporting.signing.batch-lifetime must be positive" }
        require(batchSize in 1..MAX_BATCH_SIZE) { "labos.reporting.signing.batch-size must be 1 to $MAX_BATCH_SIZE" }
        require(verificationUrl.scheme in setOf("https", "http") && verificationUrl.path.orEmpty().trimEnd('/').isEmpty()) {
            "labos.reporting.signing.verification-url is an address with no path, such as https://verify.example.in"
        }
    }

    data class Pki(
        val type: PkiType,
        /** For [PkiType.LOCAL]: the folder its root and time-stamping keys are kept in. */
        val directory: Path? = null,
        /** For [PkiType.ONLINE]: a folder of the CCA's root certificates, PEM or DER, one a file. */
        val trustAnchors: Path? = null,
        /** For [PkiType.ONLINE]: a folder of the licensed CAs' and sub-CAs' certificates, if any. */
        val intermediates: Path? = null,
        /** For [PkiType.ONLINE]: the licensed CA's RFC 3161 time-stamping service. */
        val timestampUrl: URI? = null,
    ) {
        init {
            when (type) {
                PkiType.LOCAL -> {
                    require(directory != null) { "labos.reporting.signing.pki.directory is required for the local PKI" }
                }

                PkiType.ONLINE -> {
                    require(trustAnchors != null && timestampUrl != null) {
                        "labos.reporting.signing.pki.trust-anchors and timestamp-url are required online"
                    }
                }
            }
        }
    }

    enum class PkiType {
        /**
         * A root and a time-stamping authority whose keys are in a local file, made on first use.
         * For development and tests only: its certificates are trusted nowhere else.
         */
        LOCAL,

        /** The CCA's roots, revocation data from each CA's CRL and OCSP, and a licensed CA's timestamps. */
        ONLINE,
    }

    companion object {
        const val CLASS_3 = "2.16.356.100.2.3"
        private val OID = Regex("^[0-2](\\.(0|[1-9][0-9]*))+$")
        private const val DEFAULT_BATCH_MINUTES = 10L
        private const val DEFAULT_BATCH_SIZE = 100
        private const val MAX_BATCH_SIZE = 200
    }
}
