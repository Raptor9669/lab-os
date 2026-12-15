package com.labos.specimen.internal.app

import com.labos.connect.PrinterLanguage
import com.labos.specimen.internal.domain.Label
import org.springframework.stereotype.Component
import org.thymeleaf.context.Context
import org.thymeleaf.spring6.SpringTemplateEngine
import org.thymeleaf.templatemode.TemplateMode
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Renders labels into a printer's own commands (ADR-042), from the built-in templates in
 * `specimen/labels/`, one for each printer language, for labels 50 mm by 25 mm at 203 dpi. The
 * templates print each value as it is given, so each is escaped here for its language first: in
 * ZPL every character but a letter, a digit or a space as a `^FH` hex escape, so nothing in a
 * field can end it or start a command; in TSPL, which has no escape a printer reliably reads, a
 * quote or a backslash is dropped. Its own engine, not the web pages' one: these are not pages.
 */
@Component
internal class LabelTemplates {
    private val engine =
        SpringTemplateEngine().apply {
            setTemplateResolver(
                ClassLoaderTemplateResolver().apply {
                    prefix = "specimen/labels/"
                    suffix = ".txt"
                    templateMode = TemplateMode.TEXT
                    characterEncoding = StandardCharsets.UTF_8.name()
                    isCacheable = true
                },
            )
        }

    /** The commands that print [labels], in order, on a printer that speaks [language]. */
    fun render(
        language: PrinterLanguage,
        labels: List<Label>,
    ): ByteArray {
        require(labels.isNotEmpty()) { "A print has a label" }
        val escape: (String) -> String =
            when (language) {
                PrinterLanguage.ZPL -> ::zpl
                PrinterLanguage.TSPL -> ::tspl
            }
        val escaped = labels.map { it.escaped(escape) }
        val text = engine.process(language.code, Context(Locale.ROOT, mapOf("labels" to escaped)))
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        // TSPL reads a command a line, ended by CR LF; ZPL reads its commands, not lines.
        return (lines.joinToString(LINE_END, postfix = LINE_END)).toByteArray(StandardCharsets.US_ASCII)
    }

    private fun Label.escaped(escape: (String) -> String): Label =
        Label(escape(name), escape(patient), escape(sampleId), escape(tube), escape(tests), escape(visit))

    private fun zpl(value: String): String =
        buildString {
            value.forEach { char ->
                if (char.isAsciiLetterOrDigit() || char == ' ') {
                    append(char)
                } else {
                    char.toString().toByteArray(StandardCharsets.UTF_8).forEach { append("_%02X".format(it.toInt() and BYTE)) }
                }
            }
        }

    private fun tspl(value: String): String = value.filter { it in ' '..'~' && it != '"' && it != '\\' }

    private fun Char.isAsciiLetterOrDigit(): Boolean = this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9'

    private companion object {
        const val LINE_END = "\r\n"
        const val BYTE = 0xFF
    }
}
