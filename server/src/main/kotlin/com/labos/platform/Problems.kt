package com.labos.platform

/**
 * An expected failure that becomes an RFC 9457 problem-details response (implementation guide
 * §5.3, §7.2).
 *
 * [code] is stable and machine-readable, prefixed by the module (`BILLING_CASH_LIMIT`). The
 * message is an English title; the UI shows its own translation, looked up by [i18nKey]. Neither
 * may contain patient details, because both can reach logs. Anything unexpected is an ordinary
 * exception instead, and returns a 500 with no internal detail.
 */
abstract class ApplicationProblem(
    val code: String,
    message: String,
    val httpStatus: Int,
    /** Each field that failed and why, never the value (the contract's `errors`). */
    val fieldErrors: List<FieldError> = emptyList(),
) : RuntimeException(message) {
    init {
        require(CODE_FORMAT.matches(code)) { "Problem codes are MODULE_UPPER_SNAKE_CASE: $code" }
    }

    val i18nKey: String get() = "errors.$code"

    private companion object {
        val CODE_FORMAT = Regex("^[A-Z][A-Z0-9]*(_[A-Z0-9]+)+$")
    }
}

// HTTP statuses, named here so the platform's public API stays free of web-framework types.
private const val BAD_REQUEST = 400
private const val FORBIDDEN = 403
private const val NOT_FOUND = 404
private const val CONFLICT = 409
private const val PRECONDITION_FAILED = 412
private const val UNPROCESSABLE_CONTENT = 422
private const val TOO_MANY_REQUESTS = 429

/** A business rule was broken: 422. */
open class BusinessRuleViolation(
    code: String,
    message: String,
    /** Which of the request's items broke the rule and why, when it was sent several. */
    errors: List<FieldError> = emptyList(),
) : ApplicationProblem(code, message, UNPROCESSABLE_CONTENT, errors)

/** The request conflicts with the resource's current state: 409. */
open class StateConflict(
    code: String,
    message: String,
) : ApplicationProblem(code, message, CONFLICT)

/** An illegal move in a state machine (guide §5.3). */
class IllegalTransition(
    code: String,
    from: Enum<*>,
    to: Enum<*>,
) : StateConflict(code, "Cannot move from ${from.name} to ${to.name}")

/** One invalid field and the constraint it broke, such as `NotBlank` or `Size`. */
data class FieldError(
    val field: String,
    val code: String,
)

/** The input is invalid in a way bean validation can't express: 400. */
open class InvalidInput(
    code: String,
    message: String,
    fieldErrors: List<FieldError> = emptyList(),
) : ApplicationProblem(code, message, BAD_REQUEST, fieldErrors)

/**
 * The resource doesn't exist, or belongs to another tenant: 404 either way, so another tenant's
 * records never reveal that they exist (guide §7.2).
 */
class ResourceNotFound(
    entityType: String,
) : ApplicationProblem("PLATFORM_NOT_FOUND", "No such $entityType", NOT_FOUND)

/** The client's copy is stale: its If-Match doesn't match the current version (412). */
class StaleVersion : ApplicationProblem("PLATFORM_STALE_VERSION", "The record has changed since you loaded it", PRECONDITION_FAILED)

/** A request that needs a lab came before the staff member chose one (403). */
class TenantNotSelected : ApplicationProblem("PLATFORM_TENANT_NOT_SELECTED", "Choose the lab you are working for first", FORBIDDEN)

/** What only a staff member's own session does, such as choosing a lab, asked for in a support session (403, ADR-089). */
class NotInSupportSession : ApplicationProblem("PLATFORM_NOT_IN_SUPPORT_SESSION", "Not available in a support session", FORBIDDEN)

/** The policy layer refused the action (403). */
class PermissionDenied(
    permission: String,
) : ApplicationProblem("PLATFORM_PERMISSION_DENIED", "Not permitted: $permission", FORBIDDEN)

/** The lab's plan doesn't include the feature (403): [Entitlements.require]. */
class FeatureNotIncluded(
    feature: String,
) : ApplicationProblem("PLATFORM_FEATURE_NOT_INCLUDED", "The lab's plan doesn't include $feature", FORBIDDEN)

/** One more would go over a limit of the lab's plan (422): [Entitlements.requireRoom]. */
class PlanLimitReached(
    limit: String,
    value: Long,
) : BusinessRuleViolation("PLATFORM_PLAN_LIMIT_REACHED", "The lab's plan allows $value for $limit")

/** A rate limit refused the request (429): [RateLimits.take]. */
class TooManyRequests :
    ApplicationProblem("PLATFORM_TOO_MANY_REQUESTS", "Too many requests; wait a few minutes and try again", TOO_MANY_REQUESTS)
