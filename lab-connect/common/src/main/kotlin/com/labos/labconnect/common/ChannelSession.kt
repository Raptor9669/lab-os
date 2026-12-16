package com.labos.labconnect.common

import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.Decoded
import com.labos.connect.protocol.Payload
import java.time.Duration
import java.util.UUID

/** Where a session's messages go, and what it asks of its connection. */
interface Outbox {
    /** Sends [payload] as a message of its own, with [id]. */
    fun send(
        payload: Payload,
        id: UUID = UUID.randomUUID(),
    )

    /** The cloud welcomed the device: heartbeats go every [heartbeat] from now on. */
    fun welcomed(heartbeat: Duration)

    /** The device has a new certificate: the connection closes, and the next one uses it. */
    fun renewed()
}

/**
 * A device's end of one connection, apart from the socket: what it says first, what it does with
 * each message the cloud sends, and what it does every heartbeat. Its calls come one at a time.
 */
interface ChannelSession {
    /** The protocol version the cloud agreed; the current one until it has. */
    val version: Int

    /** The socket is open: the device says hello. */
    fun opened()

    /** Handles what the cloud sent. */
    fun received(decoded: Decoded)

    /** Every heartbeat, once the cloud has welcomed the device. */
    fun beat()
}

/** How a connection ended, which decides how soon the next one is tried. */
sealed interface Ending {
    /** The cloud welcomed the device before it ended. */
    val welcomed: Boolean

    /** Closed with [code]; one of [Channel.FINAL_CLOSE_CODES] means trying again soon won't help. */
    data class Closed(
        val code: Int,
        val reason: String,
        override val welcomed: Boolean,
    ) : Ending

    /** The cloud answered the handshake with [status]: 403 for a certificate it doesn't accept. */
    data class Refused(
        val status: Int,
    ) : Ending {
        override val welcomed = false
    }

    /** The network or TLS failed, or the cloud didn't answer in time. */
    data class Failed(
        val cause: Throwable,
        override val welcomed: Boolean,
    ) : Ending

    /** The device has a new certificate, to connect with now. */
    data object Renewed : Ending {
        override val welcomed = true
    }
}
