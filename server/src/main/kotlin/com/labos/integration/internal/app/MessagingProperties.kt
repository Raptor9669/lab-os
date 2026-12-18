package com.labos.integration.internal.app

import com.labos.platform.EmailAddresses
import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/**
 * How messages are sent. [provider] and [email]'s provider have no default: a server that would send
 * messages must name its providers, so it never sends through a fake by mistake.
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
    val email: Email,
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

    /** How email is sent (implementation guide §12.4). */
    data class Email(
        val provider: EmailProvider,
        /** The address emails come from, at our domain, such as reports@mail.example.in; each shows its lab's name. */
        val from: String,
        val ses: Ses = Ses(),
    ) {
        init {
            require(EmailAddresses.isValid(from)) { "labos.integration.messaging.email.from must be an email address" }
        }
    }

    enum class EmailProvider {
        /** Sends nothing; keeps the emails for tests, and shows them in the local mailbox if [Fake.mailbox] is set. */
        FAKE,

        /** Amazon SES, in the region the server runs in, with the server's own AWS credentials. */
        SES,
    }

    data class Ses(
        /** The AWS region, such as ap-south-1 (Mumbai). */
        val region: String = "ap-south-1",
        /** Another SES endpoint than the region's own, for tests. */
        val endpoint: URI? = null,
        /** The SES configuration set that records each email's delivery, bounce and complaint, if any. */
        val configurationSet: String? = null,
    )
}
