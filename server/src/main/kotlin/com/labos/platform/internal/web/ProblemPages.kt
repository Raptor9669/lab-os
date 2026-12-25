package com.labos.platform.internal.web

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpInputMessage
import org.springframework.http.HttpMethod
import org.springframework.http.HttpOutputMessage
import org.springframework.http.HttpStatus
import org.springframework.http.InvalidMediaTypeException
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.converter.AbstractHttpMessageConverter
import org.springframework.stereotype.Component
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import org.springframework.web.servlet.LocaleResolver
import org.thymeleaf.ITemplateEngine
import org.thymeleaf.context.WebContext
import org.thymeleaf.web.servlet.JakartaServletWebApplication

/**
 * Problems as a page (ADR-161), for a file someone opened in a browser tab, such as a report's PDF:
 * the apps ask for JSON and show problems themselves, but a tab would show the JSON. The page says
 * what to do next in the browser's language, English or Hindi, and quotes the request ID.
 */
@Component
internal class ProblemPages(
    private val templates: ITemplateEngine,
    private val locales: LocaleResolver,
) {
    /** Whether [request] is a browser opening a page or a file; the apps and other clients never ask for HTML. */
    fun wantedBy(request: HttpServletRequest): Boolean {
        if (request.method != HttpMethod.GET.name()) return false
        return try {
            MediaType
                .parseMediaTypes(request.getHeaders(HttpHeaders.ACCEPT).toList())
                .any { it.equalsTypeAndSubtype(MediaType.TEXT_HTML) }
        } catch (_: InvalidMediaTypeException) {
            false
        }
    }

    fun render(
        problem: ProblemDetail,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): String {
        val exchange = JakartaServletWebApplication.buildApplication(request.servletContext).buildExchange(request, response)
        val model = mapOf("problem" to Kind.of(problem.status).key, "requestId" to RequestIdFilter.current())
        return templates.process(VIEW, WebContext(exchange, locales.resolveLocale(request), model))
    }

    /** What the page says, as its messages name it: `platform.problem-page.<key>.*`. */
    private enum class Kind(
        val key: String,
        vararg val statuses: HttpStatus,
    ) {
        SIGNED_OUT("signed-out", HttpStatus.UNAUTHORIZED),
        NOT_ALLOWED("not-allowed", HttpStatus.FORBIDDEN),
        NOT_FOUND("not-found", HttpStatus.NOT_FOUND),
        UNAVAILABLE("unavailable", HttpStatus.BAD_GATEWAY, HttpStatus.SERVICE_UNAVAILABLE, HttpStatus.GATEWAY_TIMEOUT),
        FAILED("failed"),
        ;

        companion object {
            fun of(status: Int): Kind = entries.firstOrNull { kind -> kind.statuses.any { it.value() == status } } ?: FAILED
        }
    }

    private companion object {
        const val VIEW = "platform/problem-page"
    }
}

/** Lets Spring MVC answer with [ProblemPages] when a controller's problem goes to a browser tab. */
internal class ProblemPageConverter(
    private val pages: ProblemPages,
) : AbstractHttpMessageConverter<ProblemDetail>(Charsets.UTF_8, MediaType.TEXT_HTML) {
    override fun supports(type: Class<*>): Boolean = ProblemDetail::class.java.isAssignableFrom(type)

    override fun canRead(
        type: Class<*>,
        mediaType: MediaType?,
    ): Boolean = false

    override fun canWrite(
        type: Class<*>,
        mediaType: MediaType?,
    ): Boolean = super.canWrite(type, mediaType) && current()?.let { pages.wantedBy(it.request) } == true

    override fun readInternal(
        type: Class<out ProblemDetail>,
        message: HttpInputMessage,
    ): ProblemDetail = throw UnsupportedOperationException("Problem pages are only written")

    override fun writeInternal(
        problem: ProblemDetail,
        message: HttpOutputMessage,
    ) {
        val attributes = checkNotNull(current())
        val response = checkNotNull(attributes.response)
        message.body.write(pages.render(problem, attributes.request, response).toByteArray())
    }

    private fun current(): ServletRequestAttributes? = RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes
}
