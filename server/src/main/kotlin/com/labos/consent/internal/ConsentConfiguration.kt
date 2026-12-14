package com.labos.consent.internal

import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * The consent module declares no features: it is the privacy kit, which every plan includes, Comply
 * as well, because compliance is never a paid upgrade (plan §5.2). So its use cases check no
 * entitlement.
 */
@Configuration(proxyBeanMethods = false)
internal class ConsentConfiguration {
    /**
     * Who may see and publish the lab's notices (implementation guide §8.4). Every member of staff
     * may read them, since the desk shows them to patients; the lab admin publishes them. A notice
     * holds no personal data, and keeping it is one of the lab's duties under DPDP, hence the purpose.
     */
    @Bean
    fun consentPermissions(): PermissionSet =
        PermissionSet(
            "consent",
            listOf(
                PermissionDefinition(ConsentPermissions.VIEW_NOTICE, setOf(Purpose.STATUTORY), StandardRole.entries.toSet()),
                PermissionDefinition(ConsentPermissions.PUBLISH_NOTICE, setOf(Purpose.STATUTORY), setOf(StandardRole.LAB_ADMIN)),
            ),
        )
}

internal object ConsentPermissions {
    const val VIEW_NOTICE = "consent.notice.view"
    const val PUBLISH_NOTICE = "consent.notice.publish"
}
