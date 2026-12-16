package com.labos.reporting.internal.domain

import com.labos.platform.ApplicationProblem

/** The renderer didn't answer, or failed: 503, and the request can be retried. */
class RendererUnavailable : ApplicationProblem("REPORTING_RENDERER_UNAVAILABLE", "Reports can't be rendered just now", SERVICE_UNAVAILABLE)

private const val SERVICE_UNAVAILABLE = 503
