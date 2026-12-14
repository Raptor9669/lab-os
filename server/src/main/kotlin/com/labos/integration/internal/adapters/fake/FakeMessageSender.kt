package com.labos.integration.internal.adapters.fake

import com.labos.integration.internal.adapters.MessageSender
import com.labos.integration.internal.adapters.RenderedMessage
import com.labos.integration.internal.app.MessagingProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import java.net.http.HttpClient
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Sends nothing (implementation guide §12.1). It keeps the latest messages for tests to read and,
 * when a local mailbox is set, shows each one there as an email, so a developer can read the codes
 * the demo tenant's patients are sent.
 */
@Component
@ConditionalOnProperty(prefix = "labos.integration.messaging", name = ["provider"], havingValue = "fake")
internal class FakeMessageSender(
    properties: MessagingProperties,
    jsonMapper: JsonMapper,
) : MessageSender {
    private val sent = ConcurrentLinkedDeque<RenderedMessage>()
    private val mailbox: RestClient? =
        properties.fake.mailbox?.let { mailbox ->
            RestClient
                .builder()
                .baseUrl(mailbox)
                .requestFactory(
                    JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TIMEOUT).build()).apply { setReadTimeout(TIMEOUT) },
                ).configureMessageConverters { it.registerDefaults().withJsonConverter(JacksonJsonHttpMessageConverter(jsonMapper)) }
                .build()
        }

    override fun send(message: RenderedMessage): String {
        mailbox?.let { showIn(it, message) }
        sent.addFirst(message)
        while (sent.size > KEPT) sent.pollLast()
        return "fake-${message.id}"
    }

    /** The latest few hundred messages, newest first. */
    fun sent(): List<RenderedMessage> = sent.toList()

    /** The messages sent to [mobile], newest first, of the latest few hundred. */
    fun sentTo(mobile: String): List<RenderedMessage> = sent.filter { it.mobile == mobile }

    private fun showIn(
        mailbox: RestClient,
        message: RenderedMessage,
    ) {
        val channel = message.channel.code
        mailbox
            .post()
            .uri("/api/v1/send")
            .contentType(MediaType.APPLICATION_JSON)
            .body(
                mapOf(
                    "From" to mapOf("Email" to "messages@labos.invalid", "Name" to "Lab OS fake $channel"),
                    "To" to listOf(mapOf("Email" to "${message.mobile}@$channel.labos.invalid")),
                    "Subject" to "${message.template} to ${message.mobile} by $channel",
                    "Text" to message.text,
                    "Tags" to listOf(message.template),
                ),
            ).retrieve()
            .toBodilessEntity()
    }

    private companion object {
        const val KEPT = 500
        val TIMEOUT: Duration = Duration.ofSeconds(5)
    }
}
