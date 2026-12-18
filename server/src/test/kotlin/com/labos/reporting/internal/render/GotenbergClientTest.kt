package com.labos.reporting.internal.render

import com.labos.reporting.internal.domain.RendererUnavailable
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.net.ServerSocket
import java.net.URI
import java.time.Duration

@Verifies("REQ-REPT-005")
class GotenbergClientTest {
    @Test
    fun `a renderer that isn't there is a problem the user can retry, not an error`() {
        val unused = ServerSocket(0).use { it.localPort }
        val client =
            GotenbergClient(
                RendererEndpoint { URI.create("http://127.0.0.1:$unused") },
                RendererProperties(URI.create("http://unused"), Duration.ofSeconds(2)),
            )

        val problem = shouldThrow<RendererUnavailable> { client.pdf(ReportHtml(PAGE, PAGE, PAGE), PageLayout.STANDARD) }

        problem.code shouldBe "REPORTING_RENDERER_UNAVAILABLE"
        problem.httpStatus shouldBe 503
    }

    private companion object {
        val PAGE = "<!doctype html><html><body></body></html>".toByteArray()
    }
}
