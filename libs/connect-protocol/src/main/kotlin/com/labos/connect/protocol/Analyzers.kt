package com.labos.connect.protocol

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.labos.astm.Dialect
import com.labos.astm.ResultLine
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
}

/** Where an analyzer is on the lab's network, and which side connects. */
data class AnalyzerLink(
    val mode: LinkMode,
    val host: String,
    val port: Int,
)

/** An analyzer the device reaches: how, and the dialect it speaks. */
data class AnalyzerSetup(
    val id: UUID,
    val name: String,
    val link: AnalyzerLink,
    val dialect: Dialect,
)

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
