package com.labos.integration.internal.adapters

import com.labos.integration.MessageChannel
import com.labos.integration.MessageId

/**
 * A provider's adapter for messages by some [channels] (implementation guide §12.1). Each provider
 * has one, and the fakes stand in for them in development and tests. Each channel has one sender.
 */
internal interface MessageSender {
    val channels: Set<MessageChannel>

    /**
     * Hands [message] to the provider and returns the provider's ID for it. On failure, throw an
     * exception whose message never quotes the text or the recipient: delivery records and logs its
     * kind, and the text may hold a one-time code.
     */
    fun send(message: RenderedMessage): String
}

/**
 * A message ready for a provider: its template and values, and the text they make in its language.
 * An email has a [subject] too, and goes from the lab's [senderName].
 */
internal data class RenderedMessage(
    val id: MessageId,
    val channel: MessageChannel,
    /** A mobile number, or for an email its address. */
    val recipient: String,
    val template: String,
    val language: String,
    val parameters: Map<String, String>,
    val text: String,
    val subject: String? = null,
    val senderName: String? = null,
) {
    override fun toString(): String = "RenderedMessage(id=$id, channel=$channel, template=$template, language=$language)"
}
