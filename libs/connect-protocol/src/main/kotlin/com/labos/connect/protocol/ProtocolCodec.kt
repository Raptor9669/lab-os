package com.labos.connect.protocol

import tools.jackson.core.JacksonException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.cfg.DateTimeFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.UUID

/**
 * Writes and reads channel messages as JSON (implementation guide §11.3). A peer that is newer may
 * send fields this build doesn't know, which are ignored; a message of a type this build doesn't
 * know is read as [UnknownMessage], so the receiver can refuse it without closing the channel.
 */
class ProtocolCodec {
    /** Writes [message] as its JSON text. */
    fun encode(message: Message): String {
        val envelope = mapper.createObjectNode()
        envelope.put("id", message.id.toString())
        envelope.put("type", message.type.code)
        envelope.put("v", message.v)
        envelope.put("sentAt", message.sentAt.toString())
        envelope.set("payload", mapper.valueToTree<JsonNode>(message.payload.takeUnless { it == Heartbeat } ?: emptyMap<String, Any>()))
        return mapper.writeValueAsString(envelope)
    }

    /** Reads [text] as one message. Throws [ProtocolViolation] when it isn't one. */
    fun decode(text: String): Decoded {
        val envelope = parse(text)
        val id = envelope.uuid("id")
        val code = envelope.text("type")
        val version = envelope.field("v").takeIf { it.isInt }?.intValue() ?: throw ProtocolViolation("v is not a version")
        val sentAt = envelope.instant("sentAt")
        val payload = envelope.field("payload").takeIf { it.isObject } ?: throw ProtocolViolation("payload is not an object")
        val type = MessageType.fromCode(code) ?: return UnknownMessage(id, code, version)
        return Message(id, version, sentAt, read(type, payload))
    }

    /** Writes [value] as JSON: the body of an enrolment request or response, or a payload to keep. */
    fun write(value: Any): String = mapper.writeValueAsString(value)

    /** Reads a [type] message's payload that [write] wrote. Throws [ProtocolViolation] when it isn't one. */
    fun payload(
        type: MessageType,
        json: String,
    ): Payload = read(type, parse(json))

    /**
     * Reads [text] as a [type]: the body of an enrolment request or response, or a kept value.
     * Throws [ProtocolViolation] when it isn't one.
     */
    fun <T : Any> read(
        text: String,
        type: Class<T>,
    ): T =
        try {
            mapper.readValue(text, type)
        } catch (exception: JacksonException) {
            throw ProtocolViolation("Not a ${type.simpleName}: ${exception.originalMessage}", exception)
        } catch (exception: IllegalArgumentException) {
            throw ProtocolViolation("Not a ${type.simpleName}: ${exception.message}", exception)
        }

    private fun read(
        type: MessageType,
        payload: JsonNode,
    ): Payload {
        val payloadClass =
            when (type) {
                MessageType.HELLO -> Hello::class.java
                MessageType.WELCOME -> Welcome::class.java
                MessageType.HEARTBEAT -> return Heartbeat
                MessageType.ACK -> Ack::class.java
                MessageType.PRINT -> Print::class.java
                MessageType.CERTIFICATE_REQUEST -> CertificateRequest::class.java
                MessageType.CERTIFICATE_ISSUED -> CertificateIssued::class.java
                MessageType.ANALYZERS -> Analyzers::class.java
                MessageType.ORDER_CACHE -> OrderCache::class.java
                MessageType.ANALYZER_MESSAGE -> AnalyzerMessage::class.java
            }
        return try {
            mapper.treeToValue(payload, payloadClass)
        } catch (exception: JacksonException) {
            throw ProtocolViolation("Not a ${type.code} payload: ${exception.originalMessage}", exception)
        } catch (exception: IllegalArgumentException) {
            throw ProtocolViolation("Not a ${type.code} payload: ${exception.message}", exception)
        }
    }

    private fun parse(text: String): JsonNode {
        val node =
            try {
                mapper.readTree(text)
            } catch (exception: JacksonException) {
                throw ProtocolViolation("Not JSON: ${exception.originalMessage}", exception)
            }
        return node.takeIf { it.isObject } ?: throw ProtocolViolation("A message is a JSON object")
    }

    /** Not named `required`, which JsonNode has already, and which throws Jackson's own exception. */
    private fun JsonNode.field(name: String): JsonNode = get(name)?.takeUnless { it.isNull } ?: throw ProtocolViolation("$name is missing")

    private fun JsonNode.text(field: String): String =
        field(field).takeIf { it.isString }?.stringValue() ?: throw ProtocolViolation("$field is not text")

    private fun JsonNode.uuid(field: String): UUID =
        try {
            UUID.fromString(text(field))
        } catch (exception: IllegalArgumentException) {
            throw ProtocolViolation("$field is not a UUID", exception)
        }

    private fun JsonNode.instant(field: String): Instant =
        try {
            Instant.parse(text(field))
        } catch (exception: DateTimeParseException) {
            throw ProtocolViolation("$field is not a time", exception)
        }

    private companion object {
        val mapper: JsonMapper =
            JsonMapper
                .builder()
                .addModule(KotlinModule.Builder().build())
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build()
    }
}

/** What [ProtocolCodec.decode] read: a [Message], or a message of a type this build doesn't know. */
sealed interface Decoded

/** A message of a type this build doesn't know, from a newer peer. */
data class UnknownMessage(
    val id: UUID,
    val type: String,
    val v: Int,
) : Decoded

/** Text that isn't a message of this protocol. */
class ProtocolViolation(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
