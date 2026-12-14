package com.labos.integration.internal.app

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/**
 * How text messages are sent. [provider] has no default: a server that would send messages must
 * name its provider, so it never sends through the fake by mistake.
 */
@ConfigurationProperties("labos.integration.messaging")
internal data class MessagingProperties(
    /** Where the message templates are, such as classpath:integration/message-templates.yaml. */
    val templates: String,
    val provider: Provider,
    /** How many times a failed delivery is tried again before the message fails for good. */
    val retries: Int,
    /** The wait before the first retry; each later wait is twice the one before. */
    val firstRetryDelay: Duration,
    val fake: Fake = Fake(),
) {
    init {
        require(retries >= 0) { "labos.integration.messaging.retries can't be negative" }
    }

    enum class Provider {
        /** Sends nothing; keeps the messages for tests, and shows them in a local mailbox if [Fake.mailbox] is set. */
        FAKE,
    }

    data class Fake(
        /** A Mailpit server, such as the one ./dev up starts, that shows each message as an email. */
        val mailbox: URI? = null,
    )
}
