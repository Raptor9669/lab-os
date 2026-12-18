package com.labos.platform.internal.web

import com.labos.platform.ApplicationProblem
import com.labos.platform.FieldError
import jakarta.validation.ConstraintViolation
import jakarta.validation.ConstraintViolationException
import jakarta.validation.ElementKind
import jakarta.validation.Path
import org.slf4j.LoggerFactory
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.annotation.AnnotatedMethod
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.access.AccessDeniedException
import org.springframework.util.ClassUtils
import org.springframework.util.ReflectionUtils
import org.springframework.validation.BindingResult
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingRequestHeaderException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.WebRequest
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler
import tools.jackson.databind.DatabindException

/**
 * Turns every exception from a controller into a problem response (implementation guide §5.3,
 * §7.2).
 *
 * - An [ApplicationProblem] keeps its status, code and title.
 * - Spring MVC's own exceptions, such as unreadable JSON or an unknown path, keep their status and
 *   get a platform code. Their details are dropped, because they can echo what the client sent.
 * - Invalid input lists each field or request parameter that failed and the constraint, never the
 *   value.
 * - Anything else is a bug: it is logged with the request ID and answered with a bare 500.
 */
@RestControllerAdvice
internal class ProblemDetailsAdvice : ResponseEntityExceptionHandler() {
    @ExceptionHandler(ApplicationProblem::class)
    fun applicationProblem(problem: ApplicationProblem): ResponseEntity<ProblemDetail> {
        log.debug("Problem {}", problem.code)
        val status = HttpStatusCode.valueOf(problem.httpStatus)
        val body = ProblemDetails.of(status, problem.code, problem.message ?: problem.code)
        problem.fieldErrors.takeIf { it.isNotEmpty() }?.let { body.setProperty("errors", it) }
        return ResponseEntity.status(status).body(body)
    }

    /** Thrown inside a handler, where Spring Security's filters can't see it. */
    @ExceptionHandler(AccessDeniedException::class)
    fun accessDenied(): ResponseEntity<ProblemDetail> =
        ResponseEntity
            .status(HttpStatus.FORBIDDEN)
            .body(ProblemDetails.of(HttpStatus.FORBIDDEN, "PLATFORM_PERMISSION_DENIED", "Not permitted"))

    /**
     * A request parameter that broke its contract's constraint, such as a pattern, as the generated
     * controllers check it: 400, naming the parameter as the request does. Any other violation is a bug.
     */
    @ExceptionHandler(ConstraintViolationException::class)
    fun constraintViolation(exception: ConstraintViolationException): ResponseEntity<ProblemDetail> {
        val errors = exception.constraintViolations.map(::parameterError)
        if (errors.isEmpty() || errors.any { it == null }) return unexpected(exception)
        log.debug("Rejected request: {}", exception.javaClass.simpleName)
        val body = ProblemDetails.of(HttpStatus.BAD_REQUEST, "PLATFORM_INVALID_REQUEST", "The request is invalid")
        body.setProperty("errors", errors.filterNotNull())
        return ResponseEntity.badRequest().body(body)
    }

    @ExceptionHandler(Exception::class)
    fun unexpected(exception: Exception): ResponseEntity<ProblemDetail> {
        log.error("Unexpected failure", exception)
        return ResponseEntity
            .internalServerError()
            .body(ProblemDetails.of(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL_ERROR, "Something went wrong"))
    }

    override fun handleExceptionInternal(
        ex: Exception,
        body: Any?,
        headers: HttpHeaders,
        statusCode: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        if (statusCode.is5xxServerError) log.error("Request failed", ex) else log.debug("Rejected request: {}", ex.javaClass.simpleName)
        val (code, title) = STANDARD_PROBLEMS[statusCode.value()] ?: defaultProblem(statusCode)
        val problem = ProblemDetails.of(statusCode, code, title)
        fieldErrorsOf(ex).takeIf { it.isNotEmpty() }?.let { problem.setProperty("errors", it) }
        return createResponseEntity(problem, headers, statusCode, request)
    }

    private fun fieldErrorsOf(exception: Exception): List<FieldError> =
        when (exception) {
            is MethodArgumentNotValidException -> fieldErrorsOf(exception.bindingResult)
            is HandlerMethodValidationException -> parameterErrorsOf(exception)
            is MissingRequestHeaderException -> listOf(FieldError(exception.headerName, "Required"))
            is MissingServletRequestParameterException -> listOf(FieldError(exception.parameterName, "Required"))
            is MethodArgumentTypeMismatchException -> listOf(FieldError(exception.name, "TypeMismatch"))
            is HttpMessageNotReadableException -> bodyErrorsOf(exception)
            else -> emptyList()
        }

    /** The request parameter [violation] is about, with its constraint; null when it isn't a controller method's parameter. */
    private fun parameterError(violation: ConstraintViolation<*>): FieldError? {
        val controller = ClassUtils.getUserClass(violation.rootBeanClass)
        val nodes = violation.propertyPath.toList()
        val method = nodes.firstOrNull()?.takeIf { it.kind == ElementKind.METHOD }?.`as`(Path.MethodNode::class.java)
        val parameter = nodes.getOrNull(1)?.takeIf { it.kind == ElementKind.PARAMETER }?.`as`(Path.ParameterNode::class.java)
        val handler =
            method
                ?.takeIf { AnnotatedElementUtils.hasAnnotation(controller, RestController::class.java) }
                ?.let { ReflectionUtils.findMethod(controller, it.name, *it.parameterTypes.toTypedArray()) }
        if (handler == null || parameter == null) return null
        val annotated = AnnotatedMethod(handler).methodParameters[parameter.parameterIndex]
        val named =
            listOfNotNull(
                annotated.getParameterAnnotation(RequestParam::class.java)?.let { listOf(it.name, it.value) },
                annotated.getParameterAnnotation(PathVariable::class.java)?.let { listOf(it.name, it.value) },
                annotated.getParameterAnnotation(RequestHeader::class.java)?.let { listOf(it.name, it.value) },
            ).flatten().firstOrNull { it.isNotEmpty() }
        return FieldError(named ?: parameter.name, violation.constraintDescriptor.annotation.annotationClass.java.simpleName)
    }

    private fun fieldErrorsOf(result: BindingResult): List<FieldError> =
        result.fieldErrors.map { FieldError(it.field, it.code ?: INVALID) } +
            result.globalErrors.map { FieldError(it.objectName, it.code ?: INVALID) }

    private fun parameterErrorsOf(exception: HandlerMethodValidationException): List<FieldError> =
        exception.parameterValidationResults.flatMap { result ->
            val parameter = result.methodParameter.parameterName ?: "parameter"
            result.resolvableErrors.map { error ->
                val field = (error as? org.springframework.validation.FieldError)?.field ?: parameter
                FieldError(field, error.codes?.lastOrNull() ?: INVALID)
            }
        }

    /** Names the field Jackson couldn't read, such as a missing required one; never its value. */
    private fun bodyErrorsOf(exception: HttpMessageNotReadableException): List<FieldError> {
        val path = (exception.cause as? DatabindException)?.path.orEmpty()
        val field = path.joinToString(".") { reference -> reference.propertyName ?: reference.index.toString() }
        return if (field.isEmpty()) emptyList() else listOf(FieldError(field, INVALID))
    }

    private fun defaultProblem(status: HttpStatusCode): Pair<String, String> =
        if (status.is4xxClientError) "PLATFORM_INVALID_REQUEST" to "The request is invalid" else INTERNAL_ERROR to "Something went wrong"

    private companion object {
        val log = LoggerFactory.getLogger(ProblemDetailsAdvice::class.java)
        const val INTERNAL_ERROR = "PLATFORM_INTERNAL_ERROR"
        const val INVALID = "Invalid"

        val STANDARD_PROBLEMS: Map<Int, Pair<String, String>> =
            mapOf(
                HttpStatus.BAD_REQUEST.value() to ("PLATFORM_INVALID_REQUEST" to "The request is invalid"),
                HttpStatus.NOT_FOUND.value() to ("PLATFORM_NOT_FOUND" to "Not found"),
                HttpStatus.METHOD_NOT_ALLOWED.value() to ("PLATFORM_METHOD_NOT_ALLOWED" to "Method not allowed"),
                HttpStatus.NOT_ACCEPTABLE.value() to ("PLATFORM_NOT_ACCEPTABLE" to "No acceptable representation"),
                HttpStatus.CONTENT_TOO_LARGE.value() to ("PLATFORM_CONTENT_TOO_LARGE" to "The request is too large"),
                HttpStatus.UNSUPPORTED_MEDIA_TYPE.value() to ("PLATFORM_UNSUPPORTED_MEDIA_TYPE" to "Unsupported media type"),
                HttpStatus.SERVICE_UNAVAILABLE.value() to ("PLATFORM_UNAVAILABLE" to "The service is unavailable"),
            )
    }
}
