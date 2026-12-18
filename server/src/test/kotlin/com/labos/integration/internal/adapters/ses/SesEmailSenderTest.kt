package com.labos.integration.internal.adapters.ses

import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.integration.internal.adapters.RenderedMessage
import com.labos.integration.internal.app.MessagingProperties
import com.labos.testkit.Verifies
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.net.URI
import java.time.Duration
import java.util.Base64
import java.util.UUID

/** The SES adapter against a stand-in for the SES v2 API on this machine, as SES would be called. */
@Verifies("REQ-INTG-004")
internal class SesEmailSenderTest {
    private val requests = mutableListOf<Request>()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                requests +=
                    Request(
                        exchange.requestURI.path,
                        exchange.requestHeaders.getFirst("Authorization").orEmpty(),
                        exchange.requestBody.readAllBytes().decodeToString(),
                    )
                val reply = """{"MessageId":"0100-invented-message"}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, reply.size.toLong())
                exchange.responseBody.use { it.write(reply) }
            }
            start()
        }
    private val sender =
        SesEmailSender(
            MessagingProperties(
                templates = "classpath:integration/message-templates.yaml",
                provider = MessagingProperties.Provider.FAKE,
                retries = 0,
                firstRetryDelay = Duration.ofSeconds(1),
                email =
                    MessagingProperties.Email(
                        provider = MessagingProperties.EmailProvider.SES,
                        from = "reports@mail.labos.invalid",
                        ses =
                            MessagingProperties.Ses(
                                endpoint = URI("http://127.0.0.1:${server.address.port}"),
                                configurationSet = "labos",
                            ),
                    ),
            ),
            StaticCredentialsProvider.create(AwsBasicCredentials.create("AKIDEXAMPLE", "invented-secret")),
        )

    @AfterEach
    fun stop() {
        sender.destroy()
        server.stop(0)
    }

    @Test
    fun `sends plain UTF-8 text from the lab's name, signed, and returns SES's message ID`() {
        val id = sender.send(email(senderName = "Test Lab", subject = "Test Lab से आपकी रिपोर्ट", text = "रिपोर्ट तैयार है"))

        id shouldBe "0100-invented-message"
        val request = requests.single()
        request.path shouldBe "/v2/email/outbound-emails"
        request.authorization shouldStartWith "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/"
        val body = JsonMapper().readTree(request.body)
        body["FromEmailAddress"].asString() shouldBe "\"Test Lab\" <reports@mail.labos.invalid>"
        body["Destination"]["ToAddresses"].toString() shouldBe """["invented.patient@example.com"]"""
        body["Content"]["Simple"]["Subject"]["Data"].asString() shouldBe "Test Lab से आपकी रिपोर्ट"
        body["Content"]["Simple"]["Subject"]["Charset"].asString() shouldBe "UTF-8"
        body["Content"]["Simple"]["Body"]["Text"]["Data"].asString() shouldBe "रिपोर्ट तैयार है"
        body["ConfigurationSetName"].asString() shouldBe "labos"
    }

    @Test
    fun `writes a lab's name outside plain ASCII as encoded words that never split a character`() {
        val name = "डेमो डायग्नोस्टिक्स पैथोलॉजी लैब"
        val mailbox = SesEmailSender.mailbox(name, "reports@mail.labos.invalid")

        mailbox shouldEndWith " <reports@mail.labos.invalid>"
        val words = mailbox.substringBefore(" <").split(" ")
        words.size shouldBeGreaterThan 1
        words.forEach { it.length shouldBeLessThanOrEqual MAX_ENCODED_WORD }
        words.joinToString("") { Base64.getDecoder().decode(it.removePrefix("=?UTF-8?B?").removeSuffix("?=")).decodeToString() } shouldBe
            name
        SesEmailSender.mailbox("Lab \"Quotes\"", "a@example.com") shouldStartWith "=?UTF-8?B?"
    }

    private fun email(
        senderName: String,
        subject: String,
        text: String,
    ) = RenderedMessage(
        id = MessageId(UUID.randomUUID()),
        channel = MessageChannel.EMAIL,
        recipient = "invented.patient@example.com",
        template = "reporting.report-ready",
        language = "hi",
        parameters = emptyMap(),
        text = text,
        subject = subject,
        senderName = senderName,
    )

    private data class Request(
        val path: String,
        val authorization: String,
        val body: String,
    )

    private companion object {
        const val MAX_ENCODED_WORD = 75
    }
}
