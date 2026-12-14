package com.labos.integration

import java.util.UUID

/** Text messages to patients, by SMS or WhatsApp, each from the lab's own sender (implementation guide §12). */
interface Messaging {
    /**
     * Queues [message] in the caller's transaction, which must be open, so it is sent only if that
     * transaction commits. Delivery happens after the commit, never inside it, and is retried with
     * backoff while the provider fails (guide §12.1).
     *
     * @throws IllegalArgumentException if the template is unknown, or the parameters aren't exactly
     *   its own, or a value is longer than a template variable may be.
     */
    fun send(message: OutboundMessage): MessageId
}

@JvmInline
value class MessageId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

enum class MessageChannel(
    val code: String,
) {
    SMS("sms"),
    WHATSAPP("whatsapp"),
    ;

    companion object {
        fun fromCode(code: String): MessageChannel = entries.first { it.code == code }
    }
}

/**
 * A message from one of the templates in `integration/message-templates.yaml`, with its
 * [parameters] filled in. Its string form leaves out the number and the values, which may hold a
 * one-time code, so logging one is safe.
 */
data class OutboundMessage(
    val channel: MessageChannel,
    /** An Indian mobile number: ten digits, starting 6 to 9. */
    val mobile: String,
    val template: String,
    /** The patient's language; the message goes in English when its template has no text in it. */
    val language: String,
    val parameters: Map<String, String>,
    /** Erase the values once the message is sent or fails for good, as for a one-time code. */
    val sensitive: Boolean = false,
) {
    init {
        require(MOBILE.matches(mobile)) { "A message goes to an Indian mobile number: ten digits, starting 6 to 9" }
    }

    override fun toString(): String = "OutboundMessage(channel=$channel, template=$template, language=$language)"

    private companion object {
        val MOBILE = Regex("^[6-9][0-9]{9}$")
    }
}
