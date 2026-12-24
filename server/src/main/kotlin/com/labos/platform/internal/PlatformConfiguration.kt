package com.labos.platform.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.LimitDefinition
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import com.labos.platform.internal.tenancy.TenantAwareTransactionManager
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizers
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import javax.sql.DataSource

@Configuration(proxyBeanMethods = false)
@ConfigurationPropertiesScan(basePackages = ["com.labos"])
class PlatformConfiguration {
    /** The one clock. Code takes time from it, never from `Instant.now()` (implementation guide §5.3). */
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    /**
     * Replaces Spring Boot's transaction manager, so every transaction, including the ones jOOQ
     * joins, carries the current tenant (guide §6.3).
     */
    @Bean
    fun transactionManager(
        dataSource: DataSource,
        customizers: ObjectProvider<TransactionManagerCustomizers>,
    ): PlatformTransactionManager =
        TenantAwareTransactionManager(dataSource).also { manager ->
            customizers.ifAvailable { it.customize(manager) }
        }

    @Bean
    fun transactionTemplate(transactionManager: PlatformTransactionManager): TransactionTemplate =
        TransactionTemplate(transactionManager)

    /**
     * Managing staff is the lab's access control, a security safeguard the DPDP Rules 2025 require
     * of it (rule 6), so its purpose is statutory. Sites hold no personal data, so anyone on staff
     * may list them, for any purpose. A site's details are what the lab's documents must print by
     * law, so changing them is statutory too, and the lab admin's. Which PCs are shared, and so
     * where a PIN opens a session, is access control too (ADR-060). Legal holds keep records for the
     * law, so they are statutory as well (ADR-115). The lab admin sees that a sensitive result exists
     * but not its values, so an emergency opens it to them; another admin or the quality manager
     * reviews that, since nobody reviews their own (ADR-116).
     */
    @Bean
    fun platformPermissions(): PermissionSet =
        PermissionSet(
            "platform",
            listOf(
                PermissionDefinition(
                    PlatformPermissions.VIEW_STAFF,
                    setOf(Purpose.STATUTORY),
                    setOf(StandardRole.LAB_ADMIN),
                    support = true,
                ),
                PermissionDefinition(PlatformPermissions.MANAGE_STAFF, setOf(Purpose.STATUTORY), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(PlatformPermissions.VIEW_SITES, Purpose.entries.toSet(), StandardRole.entries.toSet(), support = true),
                PermissionDefinition(PlatformPermissions.MANAGE_SITES, setOf(Purpose.STATUTORY), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(PlatformPermissions.MANAGE_DEVICES, setOf(Purpose.STATUTORY), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(PlatformPermissions.MANAGE_RETENTION, setOf(Purpose.STATUTORY), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(PlatformPermissions.OPEN_IN_EMERGENCY, setOf(Purpose.CARE), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(
                    PlatformPermissions.REVIEW_EMERGENCY_ACCESS,
                    setOf(Purpose.STATUTORY),
                    setOf(StandardRole.LAB_ADMIN, StandardRole.QUALITY_MANAGER),
                ),
                // Our own team finds and delivers again the events a listener failed for a day (ADR-150).
                PermissionDefinition(PlatformPermissions.RECOVER_EVENTS, setOf(Purpose.SUPPORT), roles = emptySet(), operators = true),
            ),
        )

    /** The limits plans set on what the platform counts (plan §5.2). */
    @Bean
    fun platformEntitlements(): EntitlementSet =
        EntitlementSet(
            "platform",
            limits = listOf(LimitDefinition(PlatformLimits.USERS, "Active staff accounts in the lab")),
        )
}

/** The platform's own permissions (guide §8.4). */
internal object PlatformPermissions {
    const val VIEW_STAFF = "platform.staff.view"
    const val MANAGE_STAFF = "platform.staff.manage"
    const val VIEW_SITES = "platform.site.view"
    const val MANAGE_SITES = "platform.site.manage"
    const val MANAGE_DEVICES = "platform.device.manage"
    const val MANAGE_RETENTION = "platform.retention.manage"
    const val OPEN_IN_EMERGENCY = "platform.emergency-access.open"
    const val REVIEW_EMERGENCY_ACCESS = "platform.emergency-access.review"
    const val RECOVER_EVENTS = "platform.undelivered-event.recover"
}

/** The platform's plan limits. Adding a staff member checks [USERS] against the active accounts. */
internal object PlatformLimits {
    const val USERS = "platform.users"
}
