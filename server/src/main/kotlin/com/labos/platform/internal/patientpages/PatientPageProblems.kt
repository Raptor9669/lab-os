package com.labos.platform.internal.patientpages

import com.labos.platform.ApplicationProblem
import com.labos.platform.PatientPage
import com.labos.platform.PermissionDenied
import com.labos.platform.TenantNotSelected
import com.labos.platform.TooManyRequests
import com.labos.platform.internal.web.RequestIdFilter
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.servlet.ModelAndView

/**
 * Shows a patient page's problems as a page in the patient's language (guide §9.1), before the
 * problem-details advice the API uses. The page never says why a link doesn't work: an unknown,
 * expired and closed link look the same, so a link reveals nothing to someone who guesses it.
 */
@ControllerAdvice(annotations = [PatientPage::class])
@Order(Ordered.HIGHEST_PRECEDENCE)
internal class PatientPageProblems {
    /** The link named no patient: [TenantNotSelected] when its token names no lab, [PermissionDenied] when no open link. */
    @ExceptionHandler(TenantNotSelected::class, PermissionDenied::class)
    fun linkClosed(): ModelAndView = page(Problem.LINK_CLOSED, HttpStatus.NOT_FOUND)

    @ExceptionHandler(TooManyRequests::class)
    fun tooManyRequests(response: HttpServletResponse): ModelAndView {
        response.setHeader("Retry-After", RETRY_AFTER_SECONDS.toString())
        return page(Problem.TOO_MANY_REQUESTS, HttpStatus.TOO_MANY_REQUESTS)
    }

    /** A problem the page's own controller didn't show on the page itself. */
    @ExceptionHandler(ApplicationProblem::class)
    fun applicationProblem(problem: ApplicationProblem): ModelAndView {
        log.info("Patient page problem {}", problem.code)
        return page(Problem.FAILED, HttpStatus.valueOf(problem.httpStatus))
    }

    @ExceptionHandler(Exception::class)
    fun unexpected(exception: Exception): ModelAndView {
        log.error("Patient page failed", exception)
        return page(Problem.FAILED, HttpStatus.INTERNAL_SERVER_ERROR)
    }

    private fun page(
        problem: Problem,
        status: HttpStatus,
    ): ModelAndView =
        ModelAndView(VIEW, mapOf("problem" to problem.key, "requestId" to RequestIdFilter.current()), status)

    /** What went wrong, as the page's messages name it: `patient-pages.problem.<key>.*`. */
    private enum class Problem(
        val key: String,
    ) {
        LINK_CLOSED("link-closed"),
        TOO_MANY_REQUESTS("too-many-requests"),
        FAILED("failed"),
    }

    private companion object {
        const val VIEW = "patient-pages/problem"
        const val RETRY_AFTER_SECONDS = 300
        val log = LoggerFactory.getLogger(PatientPageProblems::class.java)
    }
}
