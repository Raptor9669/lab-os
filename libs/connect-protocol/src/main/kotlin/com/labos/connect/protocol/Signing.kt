package com.labos.connect.protocol

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

/**
 * The signing helper offers the certificate on the signatory's DSC token, for the cloud to check and
 * register for them (implementation guide §10.4 step 1, ADR-049). The cloud's [Ack] says whether it
 * was registered, or why not.
 */
data class SigningCertificate(
    /** The signatory's certificate, then any CA certificates the token holds, in PEM. */
    val chain: String,
) : Payload

/**
 * The cloud asks the signatory's helper to sign a batch of reports (guide §10.4 step 3, ADR-049).
 * The helper shows how many reports, who signs and the batch's [SignChecksum], and signs only once
 * the signatory enters their PIN. Each item's data is signed as it is, with SHA-256 and the key of
 * the certificate [certificate] names, and only if it is what [ReportSignatures] allows.
 */
data class SignRequest(
    val batchId: UUID,
    /** The signatory's name, as the lab's staff registry records it. */
    val signatory: String,
    /** The SHA-256 fingerprint of the certificate to sign with, in lower-case hex. */
    val certificate: String,
    /** When the cloud stops waiting for the signatures. */
    val expiresAt: Instant,
    /** What to sign for each report, in the batch's order. */
    val items: List<ToSign>,
) : Payload {
    init {
        require(items.isNotEmpty()) { "A batch signs at least one report" }
        require(items.map { it.reportId }.toSet().size == items.size) { "A batch signs a report once" }
    }

    /** The checksum the helper shows, worked out from what it is asked to sign. */
    fun checksum(): String = SignChecksum.of(items.map { it.bytes() })

    data class ToSign(
        val reportId: UUID,
        /** The data to sign, in base64: what PAdES signs of the report. */
        val data: String,
    ) {
        fun bytes(): ByteArray = Base64.getDecoder().decode(data)

        override fun toString(): String = "ToSign($reportId)"

        companion object {
            fun of(
                reportId: UUID,
                data: ByteArray,
            ): ToSign = ToSign(reportId, Base64.getEncoder().encodeToString(data))
        }
    }
}

/** The signatory signed: the token's signature of each report in the batch (guide §10.4 step 4). */
data class SignResponse(
    val batchId: UUID,
    /** The certificate whose key signed, in PEM: the cloud checks it is the batch's. */
    val certificate: String,
    val signatures: List<Signed>,
) : Payload {
    data class Signed(
        val reportId: UUID,
        /** The signature, in base64. */
        val value: String,
    ) {
        fun bytes(): ByteArray = Base64.getDecoder().decode(value)

        override fun toString(): String = "Signed($reportId)"

        companion object {
            fun of(
                reportId: UUID,
                value: ByteArray,
            ): Signed = Signed(reportId, Base64.getEncoder().encodeToString(value))
        }
    }
}

/** Why a batch wasn't signed. */
enum class DeclineReason {
    /** The signatory chose not to sign it. */
    @JsonProperty("declined")
    DECLINED,

    /** No token was found, or none the helper knows how to use. */
    @JsonProperty("no_token")
    NO_TOKEN,

    /** The token holds no key for the certificate the batch is for. */
    @JsonProperty("certificate_not_found")
    CERTIFICATE_NOT_FOUND,

    /** The token refused the PIN, or is locked. */
    @JsonProperty("pin_refused")
    PIN_REFUSED,

    /** The token failed while signing. */
    @JsonProperty("token_failed")
    TOKEN_FAILED,

    /** The batch expired before the signatory signed it. */
    @JsonProperty("expired")
    EXPIRED,

    /** The batch holds something other than a report's signature ([ReportSignatures]), so none of it was signed. */
    @JsonProperty("not_a_report")
    NOT_A_REPORT,
}

/** The helper didn't sign the batch, for [reason]; the cloud closes it. */
data class SignDeclined(
    val batchId: UUID,
    val reason: DeclineReason,
    /** What the token or the helper said, for the signatory's eyes; never the PIN. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val detail: String? = null,
) : Payload {
    init {
        require(detail == null || detail.length <= MAX_DETAIL_LENGTH) { "A detail is at most $MAX_DETAIL_LENGTH characters" }
    }

    companion object {
        const val MAX_DETAIL_LENGTH = 500
    }
}

/**
 * A batch's short checksum (guide §10.4 step 4, ADR-049): SHA-256 over the SHA-256 of each report's
 * data to sign, in the batch's order, shown as its first eight bytes in four groups of hex, such as
 * `3F9A-07C2-B1D4-E865`. The staff web shows it beside the Authorise button and the helper beside
 * its PIN prompt, so the signatory sees that the batch they sign is the one they chose.
 */
object SignChecksum {
    private const val SHOWN_BYTES = 8
    private const val GROUP = 4

    /** The full checksum of [toBeSigned]. */
    fun digest(toBeSigned: List<ByteArray>): ByteArray =
        MessageDigest.getInstance("SHA-256").run {
            toBeSigned.forEach { update(MessageDigest.getInstance("SHA-256").digest(it)) }
            digest()
        }

    /** The checksum of [toBeSigned], as it is shown. */
    fun of(toBeSigned: List<ByteArray>): String = shown(digest(toBeSigned))

    /** [digest], a full checksum, as it is shown. */
    fun shown(digest: ByteArray): String =
        HexFormat
            .of()
            .withUpperCase()
            .formatHex(digest, 0, SHOWN_BYTES)
            .chunked(GROUP)
            .joinToString("-")
}

/**
 * What a signing helper sends to `POST /connect/v1/pairings` to pair with a signatory (guide §10.4
 * step 1, ADR-049): the lab's ID and a certificate request for the key pair it made. The cloud
 * answers with a [PairingStarted].
 */
data class PairingRequest(
    /** The lab's ID: the slug its staff sign in with. */
    val lab: String,
    /** A PKCS #10 certificate request, in PEM. */
    val csr: String,
)

/** The cloud's answer to a [PairingRequest]: the code the helper shows, for the signatory to enter in the staff web. */
data class PairingStarted(
    val pairingId: UUID,
    /** As the helper shows it, such as `7KQM-3XPD-W9TA`. */
    val code: String,
    val expiresAt: Instant,
)

/** Where a pairing stands, as `GET /connect/v1/pairings/{lab}/{pairingId}` gives it. */
enum class PairingStatus {
    /** The code is still to be entered. */
    @JsonProperty("waiting")
    WAITING,

    /** A signatory entered the code: the helper has its certificate. */
    @JsonProperty("paired")
    PAIRED,

    /** No one entered the code in time. */
    @JsonProperty("expired")
    EXPIRED,
}

/**
 * Where a pairing stands. Once [status] is [PairingStatus.PAIRED], the rest says who the helper is
 * and where it connects, as an [EnrolmentResponse] does for an agent.
 */
data class PairingResult(
    val status: PairingStatus,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val deviceId: UUID? = null,
    /** The helper's certificate, then the device CA's, in PEM. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val certificate: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val channelUrl: String? = null,
    /** As [EnrolmentResponse.channelTrust]. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val channelTrust: String? = null,
) {
    init {
        require((status == PairingStatus.PAIRED) == (deviceId != null && certificate != null && channelUrl != null)) {
            "Only a paired helper has a device, a certificate and a channel"
        }
    }
}
