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
 * Sends no email (implementation guide §12.1, §12.4). It keeps the latest emails for tests to read
 * and, when a local mailbox is set, delivers each one there as it would have gone, from the lab's
 * name to the patient's address, so Mailpit stands in for SES.
 */
@Component
@ConditionalOnProperty(prefix = "labos.integration.messaging.email", name = ["provider"], havingValue = "fake")
internal class FakeEmailSender(
    private val properties: MessagingProperties,
    jsonMapper: JsonMapper,
) : MessageSender {
    override val channels = setOf(MessageChannel.EMAIL)
    private val sent = ConcurrentLinkedDeque<RenderedMessage>()
    private val mailbox = properties.fake.mailbox?.let { FakeMailbox(it, jsonMapper) }

    override fun send(message: RenderedMessage): String {
        mailbox?.show(
            fromName = checkNotNull(message.senderName) { "An email names its sender" },
            fromAddress = properties.email.from,
            to = message.recipient,
            subject = checkNotNull(message.subject) { "An email has a subject" },
            text = message.text,
            template = message.template,
        )
        sent.addFirst(message)
        while (sent.size > KEPT) sent.pollLast()
        return "fake-email-${message.id}"
    }

    /** The emails sent to [address], newest first, of the latest few hundred. */
    fun sentTo(address: String): List<RenderedMessage> = sent.filter { it.recipient == address }

    private companion object {
        const val KEPT = 500
    }
}
