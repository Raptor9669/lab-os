package com.labos.integration.internal.adapters.fake

import com.labos.integration.MessageChannel
import com.labos.integration.internal.adapters.MessageSender
import com.labos.integration.internal.adapters.RenderedMessage
import com.labos.integration.internal.app.MessagingProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Sends no text messages (implementation guide §12.1). It keeps the latest messages for tests to
 * read and, when a local mailbox is set, shows each one there as an email, so a developer can read
 * the codes the demo tenant's patients are sent.
 */
@Component
@ConditionalOnProperty(prefix = "labos.integration.messaging", name = ["provider"], havingValue = "fake")
internal class FakeMessageSender(
    properties: MessagingProperties,
    jsonMapper: JsonMapper,
) : MessageSender {
    override val channels = setOf(MessageChannel.SMS, MessageChannel.WHATSAPP)
    private val sent = ConcurrentLinkedDeque<RenderedMessage>()
    private val mailbox = properties.fake.mailbox?.let { FakeMailbox(it, jsonMapper) }

    override fun send(message: RenderedMessage): String {
        val channel = message.channel.code
        mailbox?.show(
            fromName = "Lab OS fake $channel",
            fromAddress = "messages@labos.invalid",
            to = "${message.recipient}@$channel.labos.invalid",
            subject = "${message.template} to ${message.recipient} by $channel",
            text = message.text,
            template = message.template,
        )
        sent.addFirst(message)
        while (sent.size > KEPT) sent.pollLast()
        return "fake-${message.id}"
    }

    /** The latest few hundred messages, newest first. */
    fun sent(): List<RenderedMessage> = sent.toList()

    /** The messages sent to [mobile], newest first, of the latest few hundred. */
    fun sentTo(mobile: String): List<RenderedMessage> = sent.filter { it.recipient == mobile }

    private companion object {
        const val KEPT = 500
    }
}
