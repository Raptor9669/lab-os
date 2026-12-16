package com.labos.test

import com.labos.reporting.internal.render.RendererEndpoint
import com.labos.test.golden.Gotenberg
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary

/**
 * The renderer for integration tests: our Gotenberg image (infra/gotenberg), built and started by
 * the first test that renders a report, as production calls it. Tests that render nothing never
 * start it.
 */
@TestConfiguration(proxyBeanMethods = false)
class TestRendererConfiguration {
    @Bean
    @Primary
    internal fun testRendererEndpoint(): RendererEndpoint = RendererEndpoint { Gotenberg.url }
}
