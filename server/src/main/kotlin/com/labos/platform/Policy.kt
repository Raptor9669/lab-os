package com.labos.platform

/**
 * Decides whether the current actor may do something (implementation guide §8.4).
 *
 * Every use case calls [require] before it acts, and every controller method carries
 * [Requires]. Anything not explicitly allowed is denied.
 */
interface Policy {
    /**
     * Throws [PermissionDenied] unless the current actor holds [permission] for [site] (or for any
     * site, when [site] is null) and [purpose] is one the permission may be used for.
     */
    fun require(
        permission: String,
        purpose: Purpose,
        site: SiteId? = null,
    )

    /** Whether the current actor holds [permission], for showing or hiding actions. */
    fun allows(
        permission: String,
        site: SiteId? = null,
    ): Boolean

    /**
     * The standard roles the current user holds for [site] (or for any site, when [site] is null),
     * from the same active grants every check reads. Empty for any actor but a signed-in user.
     */
    fun roles(site: SiteId? = null): Set<StandardRole>
}

/** Why data is being accessed (guide §8.4). DPDP binds each use of personal data to a purpose. */
enum class Purpose(
    val code: String,
) {
    CARE("care"),
    BILLING("billing"),
    QUALITY("quality"),
    STATUTORY("statutory"),
    SUPPORT("support"),
    LEGAL("legal"),
    PATIENT_REQUEST("patient-request"),
}

/**
 * The permission a controller method needs, and the purpose of the access. An ArchUnit test fails
 * the build when a controller method has neither this nor [NoPermissionRequired].
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class Requires(
    val permission: String,
    val purpose: Purpose = Purpose.CARE,
)

/**
 * Marks a controller method that any signed-in user may call without a tenant permission, such
 * as reading their own session. [reason] says why, for review.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class NoPermissionRequired(
    val reason: String,
)

/**
 * Marks a webhook an outside service, such as a payment gateway, sends to `/webhooks/<kind>/<reference>`
 * (ADR-062). It runs as the system for the lab the [TenantReference] names, with no session; the
 * use case verifies the service's signature before it reads anything. [reason] says how, for review.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class SignedWebhook(
    val reason: String,
)

/** The roles that ship with the product (guide §8.4). Enterprise tenants add their own later. */
enum class StandardRole(
    val code: String,
) {
    FRONT_DESK("front_desk"),
    PHLEBOTOMIST("phlebotomist"),
    TECHNOLOGIST("technologist"),
    SIGNATORY("signatory"),
    QUALITY_MANAGER("quality_manager"),
    ACCOUNTS("accounts"),
    LAB_ADMIN("lab_admin"),
    ;

    companion object {
        fun fromCode(code: String): StandardRole? = entries.firstOrNull { it.code == code }
    }
}

/** One permission, the purposes it may be used for, and who holds it: standard roles, patients or operators. */
data class PermissionDefinition(
    /** `<module>.<resource>.<action>`, for example `results.result.validate`. */
    val name: String,
    val purposes: Set<Purpose>,
    val roles: Set<StandardRole>,
    /**
     * Whether patients hold it, on their own record, through a link the lab gave them (ADR-031).
     * No staff role holds a permission patients hold, and patients hold no other.
     */
    val patients: Boolean = false,
    /**
     * Whether operators hold it: our own team, in the ops console (ADR-035). No staff role and no
     * patient holds a permission operators hold, and operators hold no other.
     */
    val operators: Boolean = false,
    /**
     * Whether our support holds it in a read-only support session (ADR-089): a staff role's view of
     * the lab that changes nothing and shows no sensitive result.
     */
    val support: Boolean = false,
) {
    init {
        require(NAME_FORMAT.matches(name)) { "Permissions are <module>.<resource>.<action>: $name" }
        require(purposes.isNotEmpty()) { "Permission $name needs at least one purpose" }
        require(!patients || roles.isEmpty()) { "Permission $name is held by patients, so no staff role may hold it" }
        require(!operators || (roles.isEmpty() && !patients)) { "Permission $name is held by operators, so no one else may hold it" }
        require(!support || roles.isNotEmpty()) { "Permission $name is held by support, so it must be a staff role's" }
        require(!support || name.endsWith(".view")) { "Permission $name is held by support, so it must only view" }
    }

    val module: String get() = name.substringBefore('.')

    private companion object {
        val NAME_FORMAT = Regex("^[a-z][a-z0-9]*\\.[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*$")
    }
}

/**
 * The permissions one module defines. Each module declares a bean of this type, so the policy
 * layer knows every permission without depending on the modules above it (guide §5.1).
 */
data class PermissionSet(
    val module: String,
    val permissions: List<PermissionDefinition>,
) {
    init {
        permissions.forEach {
            require(it.module == module) { "Permission ${it.name} doesn't belong to module $module" }
        }
    }
}
