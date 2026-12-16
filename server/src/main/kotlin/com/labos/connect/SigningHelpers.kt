package com.labos.connect

import com.labos.connect.protocol.DeclineReason
import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.platform.UserId
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.UUID

/** A signatory's signing helper that is connected now (ADR-049). */
data class ConnectedHelper(
    val id: DeviceId,
    /** What the signatory called the PC it is on. */
    val name: String,
)

/**
 * Evidence that a signing helper is at a site (plan §11, ADR-049): its channel came from the same
 * network address as the channel of [agentId], one of the site's Lab Connect agents, and both are
 * connected now.
 */
data class PresenceEvidence(
    val agentId: DeviceId,
    val agentName: String,
    /** The address both came from. */
    val address: String,
)

/** What a signing helper is asked to sign for one batch (guide §10.4 step 3). */
data class SignatureRequest(
    val batchId: UUID,
    /** The signatory's name, as the staff registry records it: the helper shows it. */
    val signatory: String,
    /** The SHA-256 fingerprint of the certificate to sign with, in lower-case hex. */
    val certificateFingerprint: String,
    val expiresAt: Instant,
    /** What the token signs for each report, in the batch's order. */
    val items: List<Item>,
) {
    data class Item(
        val reportId: UUID,
        val toBeSigned: ByteArray,
    ) {
        override fun toString(): String = "Item($reportId)"
    }

    override fun toString(): String = "SignatureRequest($batchId, ${items.size} reports)"
}

/**
 * Signatories' signing helpers, for the reporting module (ADR-049). It checks no permission of its
 * own: the use case calling it has checked its own.
 */
interface SigningHelpers {
    /** [user]'s helper that is connected now: the one heard from last, when several are. */
    fun connected(user: UserId): ConnectedHelper?

    /** Evidence that [helper] is at [site] now, or null when there is none. */
    fun presence(
        helper: DeviceId,
        site: SiteId,
    ): PresenceEvidence?

    /**
     * Queues [request] for [helper], in the caller's transaction, which must exist: it goes to the
     * helper once that transaction commits, again until the helper acknowledges it, and no longer
     * once the request expires. Nothing is queued for a revoked helper.
     */
    fun requestSignatures(
        helper: DeviceId,
        request: SignatureRequest,
    )
}

/**
 * Takes what signing helpers send about signing (ADR-049). The reporting module implements it;
 * `connect` calls it once for each message the helper sends, in the helper's lab, as the helper's
 * signatory acting through the helper, outside any transaction. Each call is safe to repeat: a
 * helper sends a message again when its acknowledgement was lost. Throws [DeviceMessageRefused]
 * for what it won't take, with the reason the helper shows its signatory.
 */
interface SigningHelperReceiver {
    /** The helper offers the certificate on the signatory's token, with any CA certificates the token holds, to register. */
    fun certificateOffered(chain: List<X509Certificate>)

    /** The signatory signed batch [batchId] with [certificate]'s key: each report's signature, by report. */
    fun signed(
        batchId: UUID,
        certificate: X509Certificate,
        signatures: Map<UUID, ByteArray>,
    )

    /** The helper didn't sign batch [batchId], for [reason]; [detail] is what the token or the helper said. */
    fun declined(
        batchId: UUID,
        reason: DeclineReason,
        detail: String?,
    )
}
