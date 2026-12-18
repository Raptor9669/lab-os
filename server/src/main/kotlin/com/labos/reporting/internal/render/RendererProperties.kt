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
    /**
     * How many reports a signing batch renders at once (plan §6.6: 100 in under 2 minutes): no more
     * than the renderer's Chromium takes at once, or the rest only wait in its queue.
     */
    val concurrency: Int = DEFAULT_CONCURRENCY,
) {
    init {
        require(concurrency in 1..MAX_CONCURRENCY) { "labos.reporting.renderer.concurrency must be 1 to $MAX_CONCURRENCY" }
    }
}

private val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(30)
private const val DEFAULT_CONCURRENCY = 4
private const val MAX_CONCURRENCY = 16

/** The renderer's address, asked for on each call, so a test can start its own renderer only when one renders. */
internal fun interface RendererEndpoint {
    fun url(): URI
}
