package com.labos.reporting.internal.render

import com.labos.reporting.internal.domain.ReportModel
import org.springframework.stereotype.Component
import org.thymeleaf.context.Context
import org.thymeleaf.spring6.SpringTemplateEngine
import org.thymeleaf.templatemode.TemplateMode
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver
import java.nio.charset.StandardCharsets
import java.util.Locale

/** A report's HTML as the renderer takes it: the page, and Chromium's running header and footer. */
internal class ReportHtml(
    val index: ByteArray,
    val header: ByteArray,
    val footer: ByteArray,
)

/**
 * Renders a report's HTML from its model with the tested templates in `reporting/templates/<id>/`
 * (implementation guide §10.2). Its own engine, not the web pages' one: these are documents, and
 * their templates are versioned with the reports they make.
 */
@Component
internal class ReportTemplates {
    private val engine =
        SpringTemplateEngine().apply {
            setTemplateResolver(
                ClassLoaderTemplateResolver().apply {
                    prefix = "reporting/templates/"
                    suffix = ".html"
                    templateMode = TemplateMode.HTML
                    characterEncoding = StandardCharsets.UTF_8.name()
                    isCacheable = true
                },
            )
        }

    /** [model]'s HTML, with the lab's [logo] as a data URI, when it has one. */
    fun render(
        model: ReportModel,
        logo: String? = null,
    ): ReportHtml {
        val context = Context(Locale.ENGLISH, mapOf("report" to model, "logo" to logo))

        fun page(name: String) = engine.process("${model.template.id}/$name", context).toByteArray(StandardCharsets.UTF_8)
        return ReportHtml(page("index"), page("header"), page("footer"))
    }
}
