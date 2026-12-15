package com.labos.platform

import java.time.Instant

/** A new lab business, with its first site and the lab admin who sets up the rest (guide §24.2). */
data class ProvisionTenant(
    val slug: String,
    val legalName: String,
    val displayName: String,
    val firstSite: NewSite,
    val firstAdmin: NewStaffMember,
)

data class NewSite(
    val code: String,
    val name: String,
    val stateCode: String,
    val pincode: String,
)

data class NewStaffMember(
    val displayName: String,
    /** Where Keycloak sends the invitation to set a password, and the person's username. */
    val email: String,
)

/** A lab whose staff directory is ready: [Tenants.prepare] has run, and [Tenants.create] can follow. */
data class PreparedTenant(
    val tenantId: TenantId,
    /** The lab admin's Keycloak user ID. */
    val adminSubject: String,
)

data class ProvisionedTenant(
    val tenantId: TenantId,
    val siteId: SiteId,
    val adminUserId: UserId,
    /** The lab admin's Keycloak user ID. */
    val adminSubject: String,
)

/** Where a lab stands with us: using Lab OS, suspended, or gone with its data exported (plan §5.6). */
enum class TenantStatus(
    val code: String,
) {
    ACTIVE("active"),
    SUSPENDED("suspended"),
    EXITED("exited"),
    ;

    companion object {
        fun fromCode(code: String): TenantStatus = entries.first { it.code == code }
    }
}

/** A lab as the global tenant registry holds it: who the lab is, never any of its data. */
data class TenantSummary(
    val id: TenantId,
    val slug: String,
    val legalName: String,
    val displayName: String,
    val status: TenantStatus,
    val createdAt: Instant,
)

/**
 * The tenant registry (implementation guide §22.3), for our own team's use cases: setting labs up
 * and finding them. Labs never reach it; the one other caller is a request that names its lab
 * before any lab is set, such as a device enrolling with the lab's ID (ADR-042), which finds the
 * lab by [findBySlug] and nothing else.
 *
 * A lab is set up in two steps, so no transaction is held open while Keycloak is called:
 * [prepare] readies the staff directory, then [create] records the lab inside a transaction whose
 * tenant context is the prepared tenant, set before the transaction begins. Whatever else the
 * caller does in that transaction, such as putting the lab on a plan, commits with the lab or not
 * at all.
 */
interface Tenants {
    /** Up to [limit] labs, in slug order, after [afterSlug] when it is given. */
    fun page(
        afterSlug: String?,
        limit: Int,
    ): List<TenantSummary>

    fun find(id: TenantId): TenantSummary?

    fun findBySlug(slug: String): TenantSummary?

    /**
     * Readies Keycloak for a new lab: its organization, and the lab admin's account, invited by
     * email to set a password, as a member of it. Every step is idempotent, so preparing again
     * finishes one that failed part-way. Refuses a slug another lab has, before calling Keycloak,
     * so nobody joins another lab's organization. Call it outside any transaction.
     */
    fun prepare(tenant: ProvisionTenant): PreparedTenant

    /**
     * Records the prepared lab: the tenant, its first site, the lab admin's account and their
     * lab-admin grant, each audited under the current actor. Joins the current transaction, whose
     * tenant context must be [PreparedTenant.tenantId].
     */
    fun create(
        tenant: ProvisionTenant,
        prepared: PreparedTenant,
    ): ProvisionedTenant
}

/** Another lab has this slug (422). A slug names one lab, in addresses and in Keycloak, for good. */
class TenantSlugTaken : BusinessRuleViolation("PLATFORM_TENANT_SLUG_TAKEN", "A tenant with this slug already exists")
