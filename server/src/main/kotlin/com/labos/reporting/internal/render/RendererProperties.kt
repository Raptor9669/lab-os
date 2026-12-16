package com.labos.reporting.internal.render

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/** Where the renderer is: our Gotenberg image, inside the private network only (ADR-013, ADR-029). */
@ConfigurationProperties("labos.reporting.renderer")
internal data class RendererProperties(
    val url: URI,
    /** How long one report may take to render before the request fails. */
    val timeout: Duration = DEFAULT_TIMEOUT,
)

private val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(30)

/** The renderer's address, asked for on each call, so a test can start its own renderer only when one renders. */
internal fun interface RendererEndpoint {
    fun url(): URI
}
