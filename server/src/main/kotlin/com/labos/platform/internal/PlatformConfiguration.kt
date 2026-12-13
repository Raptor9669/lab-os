package com.labos.platform.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.LimitDefinition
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

    /** The limits plans set on what the platform counts (plan §5.2). */
    @Bean
    fun platformEntitlements(): EntitlementSet =
        EntitlementSet(
            "platform",
            limits = listOf(LimitDefinition(PlatformLimits.USERS, "Active staff accounts in the lab")),
        )
}

/** The platform's plan limits. Adding a staff member checks [USERS] against the active accounts. */
internal object PlatformLimits {
    const val USERS = "platform.users"
}
