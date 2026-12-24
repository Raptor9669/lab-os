package com.labos.connect.protocol

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.labos.astm.Dialect
import com.labos.astm.Dialects
import com.labos.astm.ResultLine
import com.labos.hl7.Hl7Dialect
import com.labos.hl7.Hl7Dialects
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** How the agent reaches an analyzer (ADR-043). */
enum class LinkMode {
    /** The agent connects to the analyzer's address. */
    @JsonProperty("connect")
    CONNECT,

    /** The agent listens on the port, and accepts a connection from the analyzer's address only. */
    @JsonProperty("listen")
    LISTEN,

    /** The analyzer is on a serial port of the agent's PC (ADR-124). */
    @JsonProperty("serial")
    SERIAL,
}

/** A serial line's parity bit. */
enum class Parity {
    @JsonProperty("none")
    NONE,

    @JsonProperty("odd")
    ODD,

    @JsonProperty("even")
    EVEN,
}

/** How each end of a serial line tells the other to wait. */
enum class FlowControl {
    @JsonProperty("none")
    NONE,

    @JsonProperty("rts-cts")
    RTS_CTS,

    @JsonProperty("xon-xoff")
    XON_XOFF,
}

/** A serial port of the agent's PC, and how the analyzer on it is set. */
data class SerialSettings(
    val port: String,
    val baudRate: Int,
    val dataBits: Int,
    val parity: Parity,
    val stopBits: Int,
    val flowControl: FlowControl,
)

/**
 * Where an analyzer is: a [host] and [port] of the lab's network and which side connects, or a [serial]
 * port. [ordersPort] is where it takes the tests it is told, on a connection of their own (ADR-134).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class AnalyzerLink(
    val mode: LinkMode,
    val host: String? = null,
    val port: Int? = null,
    val serial: SerialSettings? = null,
    val ordersPort: Int? = null,
) {
    init {
        val network = host != null && port != null
        val whole = if (mode == LinkMode.SERIAL) serial != null && host == null && port == null else serial == null && network
        require(whole) { "A serial link has serial settings, and any other a host and a port" }
        require(ordersPort == null || mode == LinkMode.LISTEN) { "Only an analyzer that connects to the agent has a port for its orders" }
    }
}

/** An analyzer the device reaches: how, and the dialect it speaks, an ASTM one or an [hl7] one (ADR-125). */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class AnalyzerSetup(
    val id: UUID,
    val name: String,
    val link: AnalyzerLink,
    val dialect: Dialect? = null,
    val hl7: Hl7Dialect? = null,
) {
    init {
        require((dialect == null) != (hl7 == null)) { "An analyzer speaks one dialect" }
        require((hl7?.orders != null) == (link.ordersPort != null)) {
            "An analyzer told its tests on a connection of their own has a port for them"
        }
    }

    companion object {
        /** The codes of every dialect an analyzer may speak. */
        val dialects: Set<String> = Dialects.codes + Hl7Dialects.codes

        /** Whether an analyzer speaking the dialect with [code] takes the tests it is told on a port of its own (ADR-134). */
        fun takesOrders(code: String): Boolean = Hl7Dialects.find(code)?.orders != null

        /** The analyzer [id], speaking the dialect with [code]. */
        fun of(
            id: UUID,
            name: String,
            link: AnalyzerLink,
            code: String,
        ): AnalyzerSetup {
            require(code in dialects) { "There is no dialect $code" }
            return AnalyzerSetup(id, name, link, Dialects.find(code), Hl7Dialects.find(code))
        }
    }
}

/** Every analyzer the device reaches (cloud to agent): it replaces the last the agent had. */
data class Analyzers(
    val analyzers: List<AnalyzerSetup>,
) : Payload

/** An order-cache entry: the analyzer's codes for the tests of a sample, until it expires. */
data class OrderEntry(
    val analyzer: UUID,
    val sampleId: String,
    val tests: List<String>,
    val expiresAt: Instant,
)

/** Order-cache entries (cloud to agent): each replaces the agent's entry for the same analyzer and sample. */
data class OrderCache(
    val entries: List<OrderEntry>,
) : Payload {
    init {
        require(entries.size <= MAX_ENTRIES) { "At most $MAX_ENTRIES entries a message" }
    }

    companion object {
        const val MAX_ENTRIES = 500
    }
}

/** A host query an analyzer sent, and the codes the agent answered with: none when it didn't know the sample. */
data class HostQuery(
    val record: Int,
    val sampleId: String,
    val tests: List<String>,
)

/**
 * One message an analyzer sent (agent to cloud, ADR-043): its frames as received, in base64, and
 * the results and host queries its dialect read from them, each value as its exact text. [problem]
 * says why the message is incomplete or couldn't be read, when it is or couldn't.
 */
data class AnalyzerMessage(
    val analyzer: UUID,
    val receivedAt: Instant,
    val frames: String,
    val results: List<ResultLine>,
    val queries: List<HostQuery>,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val problem: String? = null,
) : Payload {
    fun frameBytes(): ByteArray = Base64.getDecoder().decode(frames)

    override fun toString(): String = "AnalyzerMessage($analyzer, $receivedAt, ${results.size} results, ${queries.size} queries)"

    companion object {
        /** The longest problem kept. */
        const val MAX_PROBLEM_LENGTH = 500

        @Suppress("LongParameterList")
        fun of(
            analyzer: UUID,
            receivedAt: Instant,
            frames: ByteArray,
            results: List<ResultLine>,
            queries: List<HostQuery>,
            problem: String? = null,
        ) = AnalyzerMessage(
            analyzer,
            receivedAt,
            Base64.getEncoder().encodeToString(frames),
            results,
            queries,
            problem?.take(MAX_PROBLEM_LENGTH),
        )
    }
}
