package com.labos.test

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.internal.app.NewSite
import com.labos.platform.internal.app.NewStaffMember
import com.labos.platform.internal.app.ProvisionTenant
import com.labos.platform.internal.app.TenantProvisioning
import com.labos.platform.internal.db.AppUserRepository
import com.labos.platform.internal.db.RoleGrantRepository
import com.labos.platform.nowMicros
import com.labos.platform.todayInIst
import com.labos.saas.internal.app.Subscriptions
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.util.UUID

/** A throwaway tenant, with its first site and its lab admin. */
data class TestTenant(
    val tenantId: TenantId,
    val siteId: SiteId,
    val adminUserId: UserId,
    /** Also the alias of the tenant's Keycloak organization. */
    val slug: String,
    val adminSubject: String,
)

/** A staff member added to a test tenant. */
data class TestStaffMember(
    val userId: UserId,
    val subject: String,
)

/** Creates throwaway tenants and staff, so every test works in its own tenant and needs no clean-up. */
@Component
class TestTenants internal constructor(
    private val provisioning: TenantProvisioning,
    private val subscriptions: Subscriptions,
    private val users: AppUserRepository,
    private val grants: RoleGrantRepository,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {
    /** A new tenant on [plan]; null leaves it on none. */
    fun create(
        name: String = "Test Lab",
        plan: String? = DEFAULT_PLAN,
    ): TestTenant {
        val suffix = uniqueSuffix()
        val slug = "test-$suffix"
        val subject = "kc-$suffix"
        val provisioned =
            provisioning.provision(
                ProvisionTenant(
                    slug = slug,
                    legalName = "$name Private Limited",
                    displayName = name,
                    firstSite = NewSite(code = "MAIN", name = "$name Main Lab", stateCode = "IN-HR", pincode = "122001"),
                    firstAdmin = NewStaffMember(subject = subject, displayName = "Admin $suffix", email = null),
                ),
            )
        plan?.let { subscriptions.start(provisioned.tenantId, it, renewsOn = clock.todayInIst().plusYears(1)) }
        return TestTenant(provisioned.tenantId, provisioned.siteId, provisioned.adminUserId, slug, subject)
    }

    /**
     * Adds a staff member holding [roles], for every site or, given [site], for that one. Pass the
     * [subject] of someone already in another tenant to give one person accounts in two labs.
     */
    fun addStaff(
        tenant: TestTenant,
        vararg roles: StandardRole,
        site: SiteId? = null,
        subject: String = "kc-${uniqueSuffix()}",
    ): TestStaffMember {
        val userId = UserId.new()
        tenant.asAdmin {
            transactions.executeWithoutResult {
                val now = clock.nowMicros().atUtc()
                users.insert(
                    userId,
                    subject,
                    "Staff ${subject.takeLast(SUFFIX_LENGTH)}",
                    email = null,
                    at = now,
                    by = tenant.adminUserId.value,
                )
                roles.forEach { grants.grant(userId, it, site, now, tenant.adminUserId.value) }
            }
        }
        return TestStaffMember(userId, subject)
    }

    private fun uniqueSuffix(): String = UUID.randomUUID().toString().take(SUFFIX_LENGTH)

    companion object {
        /** A plan that includes every feature the tests use. */
        const val DEFAULT_PLAN = "lab"
        private const val SUFFIX_LENGTH = 12
    }
}

/** Runs [block] as the tenant's lab admin, the way a request from that admin would run. */
fun <T> TestTenant.asAdmin(block: () -> T): T = TenantContext.runAs(tenantId) { ActorContext.runAs(Actor.user(adminUserId, siteId), block) }

/** Runs [block] as the system, for the tenant, the way a job would run. */
fun <T> TestTenant.asSystem(block: () -> T): T = TenantContext.runAs(tenantId) { ActorContext.runAs(Actor.SYSTEM, block) }
