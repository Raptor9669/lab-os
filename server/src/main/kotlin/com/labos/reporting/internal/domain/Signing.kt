package com.labos.reporting.internal.domain

import com.labos.connect.protocol.SignChecksum
import com.labos.platform.DeviceId
import com.labos.platform.PresenceRule
import com.labos.platform.StoredFile
import com.labos.platform.TenantId
import com.labos.platform.TenantReference
import com.labos.platform.UserId
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.HexFormat
import java.util.UUID

/** A signatory's certificate, registered to sign their reports (ADR-048). */
data class SigningCertificate(
    val id: UUID,
    val userId: UserId,
    /** From the signatory's certificate up to, not including, the trusted root. */
    val chain: List<X509Certificate>,
    val registeredAt: Instant,
) {
    val certificate: X509Certificate get() = chain.first()
    val fingerprint: String get() = fingerprintOf(certificate)

    companion object {
        /** SHA-256 of [certificate]'s encoding, in lower-case hex: how the helper and the staff web name it. */
        fun fingerprintOf(certificate: X509Certificate): String = HexFormat.of().formatHex(sha256(certificate.encoded))
    }
}

enum class SignBatchStatus(
    val code: String,
) {
    /** Waiting for the signatory's token to sign it. */
    OPEN("open"),

    /** Its signatures came back, and each report it could sign is authorised. */
    COMPLETED("completed"),

    /** No signatures came in time. */
    LAPSED("lapsed"),

    /** The signing helper didn't sign it: the signatory said no, or the token couldn't (ADR-049). */
    DECLINED("declined"),

    /** The server refused what the helper sent, such as a signature that doesn't verify (ADR-049). */
    FAILED("failed"),
    ;

    companion object {
        fun fromCode(code: String): SignBatchStatus = entries.first { it.code == code }
    }
}

/**
 * Reports a signatory chose to sign together (implementation guide §10.4): each rendered once with
 * the signing time fixed, waiting for one PIN on their token to sign them all.
 */
data class SignBatch(
    val id: UUID,
    val signatoryId: UserId,
    val certificateId: UUID,
    val status: SignBatchStatus,
    val signingTime: Instant,
    val expiresAt: Instant,
    val items: List<SignBatchItem>,
    val version: Int,
    /** The signing helper it went to, the only one that may sign it; null for a batch made before helpers (ADR-049). */
    val helperId: DeviceId? = null,
    /** Why it closed as declined or failed: the helper's reason, or the problem's code. */
    val reason: String? = null,
) {
    /** SHA-256 over every report's data to sign, in order: the helper shows its start, so the signatory sees what they sign. */
    val checksum: ByteArray get() = checksumOf(items.map { it.toBeSigned })

    companion object {
        /** As the helper works it out from what it is asked to sign (ADR-049). */
        fun checksumOf(toBeSigned: List<ByteArray>): ByteArray = SignChecksum.digest(toBeSigned)
    }
}

/** One report in a batch: its PDF before signing, what the token signs, and the version it will make. */
data class SignBatchItem(
    val position: Int,
    val reportId: ReportId,
    /** The report's row version when the batch was made. */
    val reportVersion: Int,
    val versionId: ReportVersionId,
    /** SHA-256 of the report's content as rendered, to tell at signing whether anything has changed. */
    val contentHash: ByteArray,
    /** The PDF to sign; cleared once the batch completes or lapses. */
    val document: ByteArray?,
    val toBeSigned: ByteArray,
    /** Evidence the signatory was at the report's site when the batch was made, or null when there was none. */
    val presence: PresenceShown? = null,
    /** The render model [document] was made from, as JSON, which its version keeps (ADR-077); cleared with it. */
    val model: String? = null,
    /** Every signatory's share, when this signature starts a co-signing (ADR-106); null when the signatory signs alone. */
    val shares: List<SigningShare>? = null,
    /** The co-signing this signature continues (ADR-106), whose [document] already carries the earlier signatures. */
    val coSigningId: UUID? = null,
) {
    init {
        require(shares == null || coSigningId == null) { "A signature starts a co-signing or continues one" }
        require(shares == null || shares.size > 1) { "A co-signing has more than one signatory" }
    }
}

/**
 * Evidence that a signatory was at a report's site (plan §11, ADR-049): one of the site's Lab
 * Connect agents was connected from the same network [address] as their signing helper.
 */
data class PresenceShown(
    val agentId: DeviceId,
    val address: String,
)

/** How a version was signed (ADR-049): through which helper, under which presence rule, and with what evidence of presence. */
data class SigningEvidence(
    val helperId: DeviceId,
    val presenceRule: PresenceRule,
    val presence: PresenceShown?,
)

enum class ReportVersionStatus(
    val code: String,
) {
    /** Signed, and the report's current version. */
    AUTHORISED("authorised"),

    /** Replaced by an amendment. */
    SUPERSEDED("superseded"),

    /** It should never have been signed, so it stands for nothing (ADR-141). */
    VOIDED("voided"),
    ;

    companion object {
        fun fromCode(code: String): ReportVersionStatus = entries.first { it.code == code }
    }
}

/** A signed version of a report (implementation guide §10.6, §22.17): its PDF never changes. */
data class ReportVersion(
    val id: ReportVersionId,
    val reportId: ReportId,
    val number: Int,
    val status: ReportVersionStatus,
    val contentHash: ByteArray,
    /** The template it was rendered with, at the version it then had (guide §10.2). */
    val templateId: String,
    val templateVersion: Int,
    /** SHA-256 of the lab's report settings it was rendered with; null for a version signed before labs had them (ADR-075). */
    val configurationHash: ByteArray? = null,
    val file: StoredFile,
    /** SHA-256 of the signed PDF: a copy anyone holds matches it only if unchanged. */
    val sha256: ByteArray,
    val sizeBytes: Int,
    val signedBy: UserId,
    val certificateId: UUID,
    val signedAt: Instant,
    val retainUntil: Instant,
    val summary: VerificationSummary,
    /** Null for a version signed before signing helpers (ADR-049). */
    val evidence: SigningEvidence? = null,
    /** Why the version it replaces was amended; null for a first version (ADR-073). */
    val amendmentReason: String? = null,
    /** Whether some of the report's tests were still to come when it was signed (ADR-076). */
    val interim: Boolean = false,
    /** Whether it follows an interim version, which it supersedes (ADR-076). */
    val followsInterim: Boolean = false,
    /** Whether it is signed afresh after the version before it was voided (ADR-141). */
    val reissued: Boolean = false,
    /** Why, when and by whom it was voided; null while it isn't (ADR-141). */
    val voiding: VersionVoiding? = null,
)

/** Voiding a signed report (ADR-141): why it should never have been signed. */
data class VersionVoiding(
    val reason: String,
    val at: Instant,
    val by: UserId,
) {
    init {
        require(reason.isNotBlank() && reason.length <= Amendment.MAX_REASON) { "A version is voided for a reason" }
    }

    override fun toString(): String = "VersionVoiding(at=$at)"
}

/**
 * The little of a signed version its verification page shows to whoever holds the report (guide
 * §10.6): the lab, the patient's initials with age and sex, the tests and the signatory.
 */
data class VerificationSummary(
    val labName: String,
    val siteName: String,
    val patientInitials: String,
    val patientAge: String,
    val patientSex: String,
    val testNames: List<String>,
    val signatoryName: String,
    /** Those who co-signed it, in the order the report prints them (ADR-106). */
    val coSignatoryNames: List<String> = emptyList(),
) {
    /** Everyone who signed it, the first signatory first, as its pages name them. */
    val signatories: String get() = (listOf(signatoryName) + coSignatoryNames).joinToString(", ")

    override fun toString(): String = "VerificationSummary(${testNames.size} tests)"
}

/**
 * What a report's QR code carries to name its version (ADR-048): the lab's ID then the version's, as
 * a [TenantReference], so the verification page can set the lab before it reads, as row-level
 * security requires. It names a version; it is no secret, since the version's page shows only the
 * summary.
 */
data class VersionReference(
    val tenantId: TenantId,
    val versionId: ReportVersionId,
) {
    val value: String get() = TenantReference.of(tenantId, versionId.value)

    override fun toString(): String = value

    companion object {
        /** The reference [value] is, or null when it can't be one. */
        fun parse(value: String): VersionReference? =
            TenantReference.parse(value)?.let { (tenant, id) -> VersionReference(tenant, ReportVersionId(id)) }
    }
}

internal fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
