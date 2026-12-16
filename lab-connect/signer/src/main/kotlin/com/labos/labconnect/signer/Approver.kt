package com.labos.labconnect.signer

import java.security.cert.X509Certificate
import java.time.Instant
import java.util.UUID

/** What the signatory is asked to sign: who signs, how many reports, and the checksum to compare with Lab OS's. */
data class SignPrompt(
    val batchId: UUID,
    val signatory: String,
    val reports: Int,
    /** As Lab OS shows it beside the Authorise button (ADR-049). */
    val checksum: String,
    val certificate: X509Certificate,
    val expiresAt: Instant,
    /** Why the last try failed, such as a PIN the token refused, when this is another try. */
    val retry: String? = null,
)

/** The signatory's answer. */
sealed interface Approval {
    /** Sign, with the token's [pin]; the helper wipes it once used. */
    class Approved(
        val pin: CharArray,
    ) : Approval

    /** Don't sign. */
    data object Declined : Approval

    /** No answer came before the batch expired. */
    data object TimedOut : Approval
}

/** What the helper tells the signatory, as it happens. */
data class Notice(
    val level: Level,
    val text: String,
) {
    enum class Level { INFO, WARNING }
}

/** How the signatory is asked, and told: the PIN window and the tray, or a stand-in in tests. */
interface Approver {
    /** Asks the signatory about [prompt], waiting until they answer or it expires. */
    fun approve(prompt: SignPrompt): Approval

    fun tell(notice: Notice)
}
