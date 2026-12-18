package com.labos.integration.internal.adapters.ses

import com.labos.integration.MessageChannel
import com.labos.integration.internal.adapters.MessageSender
import com.labos.integration.internal.adapters.RenderedMessage
import com.labos.integration.internal.app.MessagingProperties
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sesv2.SesV2Client
import software.amazon.awssdk.services.sesv2.model.Body
import software.amazon.awssdk.services.sesv2.model.Content
import software.amazon.awssdk.services.sesv2.model.Destination
import software.amazon.awssdk.services.sesv2.model.EmailContent
import software.amazon.awssdk.services.sesv2.model.Message
import java.time.Duration
import java.util.Base64

/**
 * Sends email through Amazon SES (implementation guide §12.4): from our address under the lab's
 * name, as plain text in UTF-8, so a Hindi text arrives as written. Credentials come from where the
 * server runs, such as its ECS task role, never from configuration.
 */
@Component
@ConditionalOnProperty(prefix = "labos.integration.messaging.email", name = ["provider"], havingValue = "ses")
internal class SesEmailSender(
    private val properties: MessagingProperties,
    credentials: AwsCredentialsProvider,
) : MessageSender,
    DisposableBean {
    /** With the credentials where the server runs: its ECS task role, or the environment elsewhere. */
    @Autowired
    constructor(properties: MessagingProperties) : this(properties, DefaultCredentialsProvider.builder().build())

    override val channels = setOf(MessageChannel.EMAIL)
    private val ses = properties.email.ses
    private val client: SesV2Client =
        SesV2Client
            .builder()
            .region(Region.of(ses.region))
            .credentialsProvider(credentials)
            .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(TIMEOUT).socketTimeout(TIMEOUT))
            .apply { ses.endpoint?.let { endpointOverride(it) } }
            .build()

    override fun send(message: RenderedMessage): String {
        val subject = checkNotNull(message.subject) { "An email has a subject" }
        val senderName = checkNotNull(message.senderName) { "An email names its sender" }
        return client
            .sendEmail { request ->
                request
                    .fromEmailAddress(mailbox(senderName, properties.email.from))
                    .destination(Destination.builder().toAddresses(message.recipient).build())
                    .content(
                        EmailContent
                            .builder()
                            .simple(
                                Message
                                    .builder()
                                    .subject(utf8(subject))
                                    .body(Body.builder().text(utf8(message.text)).build())
                                    .build(),
                            ).build(),
                    ).configurationSetName(ses.configurationSet)
            }.messageId()
    }

    override fun destroy() = client.close()

    companion object {
        private val TIMEOUT: Duration = Duration.ofSeconds(10)
        private val PLAIN_NAME = Regex("^[A-Za-z0-9 !#$%&'*+/=?^_`{|}~.-]*$")

        /** An encoded word holds at most 75 characters: 45 bytes make 60 in base64, with 12 around them. */
        private const val ENCODED_WORD_BYTES = 45

        /**
         * The From mailbox: [name] and [address] as RFC 5322 writes them. A name in plain ASCII is
         * quoted; any other, such as one in Devanagari, is RFC 2047 encoded words, never splitting a
         * character between two.
         */
        fun mailbox(
            name: String,
            address: String,
        ): String {
            val display = if (PLAIN_NAME.matches(name)) "\"$name\"" else encodedWords(name)
            return "$display <$address>"
        }

        private fun encodedWords(name: String): String {
            val words = mutableListOf<String>()
            val word = StringBuilder()
            name.codePoints().forEach { codePoint ->
                val character = String(Character.toChars(codePoint))
                if (utf8Length(word) + utf8Length(character) > ENCODED_WORD_BYTES) {
                    words += word.toString()
                    word.clear()
                }
                word.append(character)
            }
            words += word.toString()
            return words.joinToString(" ") { "=?UTF-8?B?${Base64.getEncoder().encodeToString(it.toByteArray(Charsets.UTF_8))}?=" }
        }

        private fun utf8Length(text: CharSequence): Int = text.toString().toByteArray(Charsets.UTF_8).size

        private fun utf8(text: String): Content = Content.builder().data(text).charset("UTF-8").build()
    }
}
