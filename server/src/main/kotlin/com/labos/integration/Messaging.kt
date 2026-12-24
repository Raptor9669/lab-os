package com.labos.integration

import com.labos.platform.EmailAddresses
import java.time.Instant
import java.util.UUID

/**
 * Messages to patients, by SMS or WhatsApp from the lab's own sender, or by email under the lab's
 * name (implementation guide §12).
 */
interface Messaging {
    /**
     * Queues [message] in the caller's transaction, which must be open, so it is sent only if that
     * transaction commits. Delivery happens after the commit, never inside it, and is retried with
     * backoff while the provider fails (guide §12.1).
     *
     * @throws IllegalArgumentException if the template is unknown, or the parameters aren't exactly
     *   its own, or a value is longer than a template variable may be, or the message goes by email
     *   and the template has no subject.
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
    EMAIL("email"),
    ;

    companion object {
        /** The channels that reach a mobile number, as one-time codes to a number go. */
        val TEXT: List<MessageChannel> = listOf(SMS, WHATSAPP)

        fun fromCode(code: String): MessageChannel = entries.first { it.code == code }
    }
}

/**
 * A message from one of the templates in `integration/message-templates.yaml`, with its
 * [parameters] filled in. Its string form leaves out the recipient and the values, which may hold a
 * one-time code, so logging one is safe.
 */
data class OutboundMessage(
    val channel: MessageChannel,
    /**
     * By SMS or WhatsApp, an Indian mobile number: ten digits, starting 6 to 9. By email, an
     * address as [EmailAddresses] accepts it.
     */
    val recipient: String,
    val template: String,
    /** The patient's language; the message goes in English when its template has no text in it. */
    val language: String,
    val parameters: Map<String, String>,
    /** Erase the values once the message is sent or fails for good, as for a one-time code. */
    val sensitive: Boolean = false,
    /** When it may go at the soonest, such as after a lab's quiet hours; null for now. */
    val notBefore: Instant? = null,
) {
    init {
        if (channel == MessageChannel.EMAIL) {
            require(EmailAddresses.isValid(recipient)) { "An email goes to one email address" }
        } else {
            require(MOBILE.matches(recipient)) { "A text message goes to an Indian mobile number: ten digits, starting 6 to 9" }
        }
    }

    override fun toString(): String = "OutboundMessage(channel=$channel, template=$template, language=$language)"

    private companion object {
        val MOBILE = Regex("^[6-9][0-9]{9}$")
    }
}
