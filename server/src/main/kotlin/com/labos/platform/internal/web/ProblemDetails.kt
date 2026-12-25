package com.labos.platform.internal.web

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.net.URI

/**
 * Builds every problem response the same way (implementation guide §7.2): an RFC 9457 problem
 * with a stable `code`, an English `title`, the `i18nKey` the UI translates, and the request ID.
 * Never a stack trace, SQL or anything the client sent.
 */
internal object ProblemDetails {
    private const val TYPE_PREFIX = "urn:labos:problem:"

    fun of(
        status: HttpStatusCode,
        code: String,
        title: String,
    ): ProblemDetail =
        ProblemDetail.forStatus(status).apply {
            type = URI.create(TYPE_PREFIX + code)
            this.title = title
            setProperty("code", code)
            setProperty("i18nKey", "errors.$code")
            RequestIdFilter.current()?.let { setProperty("requestId", it) }
        }
}

/** Writes problems from servlet filters, which run before Spring MVC and its exception handlers, as a page in a browser tab. */
@Component
internal class ProblemResponseWriter(
    private val mapper: JsonMapper,
    private val pages: ProblemPages,
) {
    fun write(
        request: HttpServletRequest,
        response: HttpServletResponse,
        problem: ProblemDetail,
    ) {
        response.status = problem.status
        if (pages.wantedBy(request)) {
            response.contentType = MediaType.TEXT_HTML_VALUE
            response.characterEncoding = Charsets.UTF_8.name()
            response.outputStream.write(pages.render(problem, request, response).toByteArray())
            return
        }
        response.contentType = MediaType.APPLICATION_PROBLEM_JSON_VALUE
        mapper.writeValue(response.outputStream, problem)
    }
}
