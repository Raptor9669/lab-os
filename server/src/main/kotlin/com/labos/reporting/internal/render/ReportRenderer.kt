package com.labos.reporting.internal.render

import com.labos.reporting.internal.domain.ReportModel
import org.springframework.stereotype.Component

/** A report's PDF from its model: the template's HTML, through the renderer (implementation guide §10.1). */
@Component
internal class ReportRenderer(
    private val templates: ReportTemplates,
    private val gotenberg: GotenbergClient,
) {
    fun pdf(model: ReportModel): ByteArray = gotenberg.pdf(templates.render(model))
}
