package com.labos.integration.internal.app

import com.labos.integration.internal.adapters.PaymentGatewayAdapter
import com.labos.integration.internal.adapters.simulator.SimulatorGateway
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.json.JsonMapper

internal object IntegrationPermissions {
    const val MANAGE_PAYMENT_GATEWAY = "integration.payment-gateway.manage"
    const val VIEW_FAILED_MESSAGES = "integration.failed-message.view"
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PaymentsProperties::class)
internal class PaymentsConfiguration {
    /**
     * Only the lab admin connects the lab's payment gateway, which takes its money (ADR-062). Our
     * own team sees the lab's failed messages in the ops console.
     */
    @Bean
    fun integrationPermissions(): PermissionSet =
        PermissionSet(
            "integration",
            listOf(
                PermissionDefinition(IntegrationPermissions.MANAGE_PAYMENT_GATEWAY, setOf(Purpose.BILLING), setOf(StandardRole.LAB_ADMIN)),
                // Our own team sees each lab's messages that failed for good, without recipients or values (guide §12.1).
                PermissionDefinition(
                    IntegrationPermissions.VIEW_FAILED_MESSAGES,
                    setOf(Purpose.SUPPORT),
                    roles = emptySet(),
                    operators = true,
                ),
            ),
        )

    /** Every gateway's adapter, enabled or not: an account connected earlier still verifies its webhooks. */
    @Bean
    fun simulatorGateway(mapper: JsonMapper): PaymentGatewayAdapter = SimulatorGateway(mapper)
}
