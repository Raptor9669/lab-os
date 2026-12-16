package com.labos.connect.protocol

/**
 * The protocol versions this build speaks (implementation guide §11.3). The server speaks the
 * current version and the one before it (plan §12.2 rule 6); version 1 is the first.
 */
object ProtocolVersions {
    const val CURRENT = 1

    /** Every version this build speaks, oldest first. */
    val SUPPORTED: List<Int> = listOf(CURRENT)

    /** The newest version both this build and a peer that speaks [offered] speak, or null when there is none. */
    fun agree(offered: Collection<Int>): Int? = SUPPORTED.filter { it in offered }.maxOrNull()
}

/** Where the channel lives on the server, and the codes the server closes it with. */
object Channel {
    const val PATH = "/connect/v1/channel"
    const val ENROLMENT_PATH = "/connect/v1/enrolments"

    /** Where a signing helper starts pairing; `<this>/<lab>/<pairing ID>` says where it stands (ADR-049). */
    const val PAIRING_PATH = "/connect/v1/pairings"

    /** The largest message either side sends or takes, in bytes of UTF-8. */
    const val MAX_MESSAGE_BYTES = 1_048_576

    /** The message broke the protocol, such as a message that isn't JSON or comes before `hello`. */
    const val CLOSE_PROTOCOL_VIOLATION = 4400

    /** The device's certificate is no longer accepted, such as one a newer certificate replaced. */
    const val CLOSE_CERTIFICATE_REFUSED = 4401

    /** The lab revoked the device: it must be enrolled again. */
    const val CLOSE_REVOKED = 4403

    /** The agent speaks no protocol version the server speaks. */
    const val CLOSE_NO_COMMON_VERSION = 4406

    /** Another connection with the same device took over. */
    const val CLOSE_REPLACED = 4409

    /** Codes after which the agent stops reconnecting soon: someone must act first. */
    val FINAL_CLOSE_CODES: Set<Int> = setOf(CLOSE_CERTIFICATE_REFUSED, CLOSE_REVOKED, CLOSE_NO_COMMON_VERSION, CLOSE_REPLACED)
}
