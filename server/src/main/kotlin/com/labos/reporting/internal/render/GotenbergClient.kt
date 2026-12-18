package com.labos.reporting.internal.render

import com.labos.reporting.internal.domain.RendererUnavailable
import org.slf4j.LoggerFactory
import org.springframework.core.io.ByteArrayResource
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import java.net.http.HttpClient
import java.time.Duration

/**
 * Turns a report's HTML into a PDF with Chromium, through Gotenberg's HTML route (implementation
 * guide §10.3). Every report is A4, with room above and below the page for the running header
 * and footer, or for a pre-printed letterhead. Gotenberg keeps nothing.
 */
@Component
internal class GotenbergClient(
    private val endpoint: RendererEndpoint,
    properties: RendererProperties,
) {
    private val client: RestClient =
        RestClient
            .builder()
            .requestFactory(
                JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build()).apply {
                    setReadTimeout(properties.timeout)
                },
            ).build()

    /** The PDF of [html], with [layout]'s margins. */
    fun pdf(
        html: ReportHtml,
        layout: PageLayout,
    ): ByteArray {
        val form = LinkedMultiValueMap<String, Any>()
        form.add("files", named("index.html", html.index))
        form.add("files", named("header.html", html.header))
        form.add("files", named("footer.html", html.footer))
        A4.forEach { (field, value) -> form.add(field, value) }
        form.add("marginTop", "${layout.topMm}mm")
        form.add("marginBottom", "${layout.bottomMm}mm")
        val pdf =
            try {
                client
                    .post()
                    .uri(endpoint.url().resolve("/forms/chromium/convert/html"))
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(form)
                    .retrieve()
                    .body(ByteArray::class.java)
            } catch (cause: RestClientException) {
                log.warn("The renderer failed: {}", cause.message)
                throw RendererUnavailable()
            }
        return pdf?.takeIf { it.isNotEmpty() } ?: throw RendererUnavailable()
    }

    /** Gotenberg tells the page from the header and footer by their file names. */
    private fun named(
        name: String,
        bytes: ByteArray,
    ) = object : ByteArrayResource(bytes) {
        override fun getFilename(): String = name
    }

    private companion object {
        val log = LoggerFactory.getLogger(GotenbergClient::class.java)
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(2)

        /** A4, with the side margins of every layout; the top and bottom ones are the layout's. */
        val A4 =
            mapOf(
                "paperWidth" to "210mm",
                "paperHeight" to "297mm",
                "marginLeft" to "15mm",
                "marginRight" to "15mm",
                "printBackground" to "true",
            )
    }
}
