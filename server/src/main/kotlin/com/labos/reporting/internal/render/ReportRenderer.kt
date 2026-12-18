package com.labos.reporting.internal.render

import com.labos.reporting.internal.domain.ReportModel
import org.springframework.stereotype.Component

/** A report's PDF from its model: the template's HTML, through the renderer (implementation guide §10.1). */
@Component
internal class ReportRenderer(
    private val templates: ReportTemplates,
    private val gotenberg: GotenbergClient,
) {
    fun pdf(
        model: ReportModel,
        layout: PageLayout = PageLayout.STANDARD,
    ): ByteArray = gotenberg.pdf(templates.render(model), layout)
}

/**
 * An A4 page's top and bottom margins, in millimetres: where the running header and footer go, or,
 * on pre-printed stationery, the room its letterhead takes (ADR-077).
 */
internal data class PageLayout(
    val topMm: Int,
    val bottomMm: Int,
) {
    companion object {
        /** The margins the general template's running header and footer fit in. */
        val STANDARD = PageLayout(topMm = 34, bottomMm = 18)
    }
}
