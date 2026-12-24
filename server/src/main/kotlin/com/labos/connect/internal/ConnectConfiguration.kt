package com.labos.connect.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.FeatureDefinition
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ConnectProperties::class)
internal class ConnectConfiguration {
    /**
     * Who works with devices (implementation guide §8.4, ADR-042). The lab admin enrols and revokes
     * devices, sets up their printers and says who hears when one goes offline. Everyone who makes labels, works at the bench or
     * administers the lab sees printers and their jobs. Signatories pair their own signing helpers
     * (ADR-049); the lab admin sees and revokes everyone's, as devices.
     */
    @Bean
    fun connectPermissions(): PermissionSet {
        val admin = setOf(StandardRole.LAB_ADMIN)
        val printers =
            setOf(
                StandardRole.FRONT_DESK,
                StandardRole.PHLEBOTOMIST,
                StandardRole.TECHNOLOGIST,
                StandardRole.SIGNATORY,
                StandardRole.LAB_ADMIN,
            )
        val care = setOf(Purpose.CARE)
        return PermissionSet(
            "connect",
            listOf(
                PermissionDefinition(ConnectPermissions.VIEW_DEVICES, care, admin, support = true),
                PermissionDefinition(ConnectPermissions.ENROL_DEVICES, care, admin),
                PermissionDefinition(ConnectPermissions.REVOKE_DEVICES, care, admin),
                PermissionDefinition(ConnectPermissions.MANAGE_OFFLINE_ALERTS, care, admin),
                PermissionDefinition(ConnectPermissions.MANAGE_PRINTERS, care, admin),
                PermissionDefinition(ConnectPermissions.VIEW_PRINTERS, care, printers, support = true),
                PermissionDefinition(ConnectPermissions.PAIR_SIGNING_HELPERS, care, setOf(StandardRole.SIGNATORY)),
                // Our own team sees each lab's devices, which hold no patient data, in the ops console (ADR-035).
                PermissionDefinition(ConnectPermissions.OVERSEE_DEVICES, setOf(Purpose.SUPPORT), roles = emptySet(), operators = true),
            ),
        )
    }

    /** What plans include of the connect module (plan §5.3): Lab Connect is part of the LIS. */
    @Bean
    fun connectEntitlements(): EntitlementSet =
        EntitlementSet(
            "connect",
            features = listOf(FeatureDefinition(ConnectFeatures.DEVICES, "Lab Connect devices and the printers they reach")),
        )
}

/** The connect module's features. Every LIS plan includes [DEVICES]; Comply doesn't (plan §5.3). */
internal object ConnectFeatures {
    const val DEVICES = "connect.devices"
}

internal object ConnectPermissions {
    const val VIEW_DEVICES = "connect.device.view"
    const val ENROL_DEVICES = "connect.device.enrol"
    const val REVOKE_DEVICES = "connect.device.revoke"
    const val MANAGE_OFFLINE_ALERTS = "connect.offline-alert.manage"
    const val MANAGE_PRINTERS = "connect.printer.manage"
    const val VIEW_PRINTERS = "connect.printer.view"
    const val PAIR_SIGNING_HELPERS = "connect.signing-helper.pair"
    const val OVERSEE_DEVICES = "connect.device.oversee"
}
