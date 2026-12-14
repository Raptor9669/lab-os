package com.labos.integration.internal.adapters

import com.labos.integration.MessageChannel
import com.labos.integration.MessageId

/**
 * A provider's adapter for text messages (implementation guide §12.1). Each provider has one, and
 * the fake stands in for them in development and tests.
 */
internal interface MessageSender {
    /**
     * Hands [message] to the provider and returns the provider's ID for it. On failure, throw an
     * exception whose message never quotes the text or the number: delivery records and logs its
     * kind, and the text may hold a one-time code.
     */
    fun send(message: RenderedMessage): String
}

/** A message ready for a provider: its template and values, and the text they make in its language. */
internal data class RenderedMessage(
    val id: MessageId,
    val channel: MessageChannel,
    val mobile: String,
    val template: String,
    val language: String,
    val parameters: Map<String, String>,
    val text: String,
) {
    override fun toString(): String = "RenderedMessage(id=$id, channel=$channel, template=$template, language=$language)"
}
