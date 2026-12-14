package com.labos.consent.internal.web

import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.web.servlet.ModelAndView
import org.springframework.web.servlet.view.RedirectView

/** What the consent module's patient pages share (ADR-031, ADR-032). */
internal object ConsentPages {
    /** The notice language the patient chose, else the first of their browser's in [offered], else the first offered. */
    fun languageFor(
        offered: List<String>,
        chosen: String?,
        request: HttpServletRequest,
    ): String =
        chosen?.takeIf { it in offered }
            ?: request.locales.asSequence().map { it.language }.firstOrNull { it in offered }
            ?: offered.first()

    /** Sends the browser to [path] on this server with a GET, so reloading the page sends nothing twice. */
    fun redirect(path: String): ModelAndView =
        ModelAndView(
            RedirectView(path, true).apply {
                setStatusCode(HttpStatus.SEE_OTHER)
                setExposeModelAttributes(false)
            },
        )
}
