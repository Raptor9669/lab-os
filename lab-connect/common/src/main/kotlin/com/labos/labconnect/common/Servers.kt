package com.labos.labconnect.common

import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolViolation
import java.net.URI

/** What a device needs to know of the Lab OS server it enrols or pairs with. */
object Servers {
    private val codec = ProtocolCodec()
    private val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "::1", "[::1]")

    /** Whether a one-time code may go to [server]: over HTTPS, or plain HTTP to this same machine, for development. */
    fun isSafe(server: URI): Boolean = server.scheme == "https" || (server.scheme == "http" && server.host in LOCAL_HOSTS)

    /** The problem code in a refusal's [body], if it carries one. */
    fun problemCode(body: String): String? =
        try {
            codec.read(body, Problem::class.java).code
        } catch (_: ProtocolViolation) {
            null
        }

    /** The parts of a problem response a device reads. */
    private data class Problem(
        val code: String? = null,
    )
}
