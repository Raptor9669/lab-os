package com.labos.integration.internal.adapters.fake

import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.time.Duration

/**
 * A local Mailpit server, such as the one ./dev up starts, that shows what the fakes would have sent
 * as emails, through its send API, so a developer can read them (implementation guide §4.2).
 */
internal class FakeMailbox(
    mailbox: URI,
    jsonMapper: JsonMapper,
) {
    private val client: RestClient =
        RestClient
            .builder()
            .baseUrl(mailbox)
            .requestFactory(
                JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TIMEOUT).build()).apply { setReadTimeout(TIMEOUT) },
            ).configureMessageConverters { it.registerDefaults().withJsonConverter(JacksonJsonHttpMessageConverter(jsonMapper)) }
            .build()

    /** Shows an email from [fromName] at [fromAddress] to [to], tagged with its message [template]. */
    fun show(
        fromName: String,
        fromAddress: String,
        to: String,
        subject: String,
        text: String,
        template: String,
    ) {
        client
            .post()
            .uri("/api/v1/send")
            .contentType(MediaType.APPLICATION_JSON)
            .body(
                mapOf(
                    "From" to mapOf("Email" to fromAddress, "Name" to fromName),
                    "To" to listOf(mapOf("Email" to to)),
                    "Subject" to subject,
                    "Text" to text,
                    "Tags" to listOf(template),
                ),
            ).retrieve()
            .toBodilessEntity()
    }

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(5)
    }
}
