package com.labos.connect.protocol

import com.networknt.schema.InputFormat
import com.networknt.schema.Schema
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SpecificationVersion
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.File

/** The Kotlin messages and the protocol's JSON Schemas in contracts/lab-connect agree (ADR-042). */
class ProtocolSchemaTest {
    private val folder = File(checkNotNull(System.getProperty("labos.lab-connect.schemas")) { "Run tests through Gradle" }, "v1")
    private val registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
    private val codec = ProtocolCodec()
    private val mapper = JsonMapper.builder().build()

    @Test
    fun `each type of message has a schema, and no schema is left without a type`() {
        val schemas = folder.listFiles().orEmpty().map { it.name.removeSuffix(".schema.json") }.toSet()

        schemas shouldBe MessageType.entries.map { it.code }.toSet() +
            setOf(
                "envelope",
                "enrolment-request",
                "enrolment-response",
                "pairing-request",
                "pairing-started",
                "pairing-result",
            )
    }

    @Test
    fun `every message the codec writes follows the envelope's schema and its type's`() {
        Examples.messages.forEach { message ->
            val text = codec.encode(message)
            val envelope = mapper.readTree(text)

            errors("envelope", text).shouldBeEmpty()
            errors(message.type.code, mapper.writeValueAsString(envelope.get("payload"))).shouldBeEmpty()
        }
    }

    @Test
    fun `enrolment requests and responses follow their schemas`() {
        errors("enrolment-request", codec.write(Examples.enrolmentRequest)).shouldBeEmpty()
        Examples.enrolmentResponses.forEach { errors("enrolment-response", codec.write(it)).shouldBeEmpty() }
    }

    @Test
    fun `pairing requests and answers follow their schemas`() {
        errors("pairing-request", codec.write(Examples.pairingRequest)).shouldBeEmpty()
        errors("pairing-started", codec.write(Examples.pairingStarted)).shouldBeEmpty()
        Examples.pairingResults.forEach { errors("pairing-result", codec.write(it)).shouldBeEmpty() }
        errors("pairing-result", """{"status":"waiting","deviceId":"01972b4e-6b1d-7c4e-9a10-3f2b1c0d9e8a"}""").shouldNotBeEmpty()
    }

    @Test
    fun `the schemas refuse what version 1 doesn't have`() {
        val ack = mapper.readTree(codec.encode(Examples.messages.first { it.payload is Ack })).get("payload") as JsonNode

        errors(
            "ack",
            mapper.writeValueAsString((ack.deepCopy() as tools.jackson.databind.node.ObjectNode).put("printedAt", "now")),
        ).shouldNotBeEmpty()
        errors("ack", """{"messageId":"01972b4e-6b1d-7c4e-9a10-3f2b1c0d9e8a","outcome":"maybe"}""").shouldNotBeEmpty()
        errors("envelope", """{"id":"x","type":"Print","v":0,"sentAt":"now","payload":{}}""").shouldNotBeEmpty()
    }

    private fun errors(
        schema: String,
        json: String,
    ) = schema(schema).validate(json, InputFormat.JSON).map { "${it.instanceLocation}: ${it.message}" }

    private fun schema(name: String): Schema = File(folder, "$name.schema.json").inputStream().use(registry::getSchema)
}
