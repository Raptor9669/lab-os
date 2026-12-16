package com.labos.test.golden

import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.ClassPathResource
import org.springframework.http.MediaType
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.images.builder.ImageFromDockerfile
import java.net.URI
import java.nio.file.Path
import java.time.Duration

/** A report's HTML as the renderer takes it: the page, with Chromium's running header and footer. */
data class ReportFixture(
    val name: String,
    val index: ByteArray,
    val header: ByteArray,
    val footer: ByteArray,
) {
    companion object {
        /** The fixture in src/test/resources/reports/fixtures/[name]/. */
        fun load(name: String): ReportFixture {
            fun file(file: String) = ClassPathResource("reports/fixtures/$name/$file").contentAsByteArray
            return ReportFixture(name, file("index.html"), file("header.html"), file("footer.html"))
        }
    }
}

/**
 * Our Gotenberg image (infra/gotenberg), built from its Dockerfile and started once for every
 * test that renders, as the server will call it in production (implementation guide §10.3).
 */
object Gotenberg {
    private const val PORT = 3000
    private val STARTUP: Duration = Duration.ofMinutes(2)

    /** A4, with room above and below the page body for the running header and footer. */
    private val A4_PAGE =
        mapOf(
            "paperWidth" to "210mm",
            "paperHeight" to "297mm",
            "marginTop" to "24mm",
            "marginBottom" to "18mm",
            "marginLeft" to "15mm",
            "marginRight" to "15mm",
            "printBackground" to "true",
        )

    private val container: GenericContainer<*> by lazy {
        val dockerfile = Path.of(System.getProperty("labos.gotenberg.dir") ?: error("Run the tests through Gradle"))
        GenericContainer(ImageFromDockerfile("labos/gotenberg", false).withFileFromPath(".", dockerfile))
            .withExposedPorts(PORT)
            .waitingFor(Wait.forHttp("/health").forPort(PORT).withStartupTimeout(STARTUP))
            .apply { start() }
    }

    /** Where the started image listens, for the server's own renderer client in integration tests. */
    val url: URI by lazy { URI.create("http://${container.host}:${container.getMappedPort(PORT)}") }

    private val client: RestClient by lazy { RestClient.create(url.toString()) }

    /** Renders [report] to a PDF with Chromium's HTML route. */
    fun render(report: ReportFixture): ByteArray {
        val form = LinkedMultiValueMap<String, Any>()
        form.add("files", named("index.html", report.index))
        form.add("files", named("header.html", report.header))
        form.add("files", named("footer.html", report.footer))
        A4_PAGE.forEach { (field, value) -> form.add(field, value) }
        return checkNotNull(
            client
                .post()
                .uri("/forms/chromium/convert/html")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(form)
                .retrieve()
                .body(ByteArray::class.java),
        ) { "Gotenberg returned no PDF for ${report.name}" }
    }

    /** Gotenberg tells the page from the header and footer by their file names. */
    private fun named(
        filename: String,
        content: ByteArray,
    ) = object : ByteArrayResource(content) {
        override fun getFilename() = filename
    }
}
