package com.labos.orders.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.FeatureDefinition
import com.labos.platform.LimitDefinition
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration(proxyBeanMethods = false)
internal class OrdersConfiguration {
    /**
     * Who makes and sees visits (implementation guide §8.4). Whoever registers patients makes
     * their visits and attaches their prescriptions (ADR-058); everyone on staff sees them, for
     * care, billing and quality. The bench sends tests out, to the reference labs the lab admin
     * keeps (ADR-066). The desk and the lab admin correct a visit's referring doctor (ADR-074),
     * and cancel its tests; one with all its values only the lab admin or a signatory (ADR-100).
     */
    @Bean
    fun ordersPermissions(): PermissionSet =
        PermissionSet(
            "orders",
            listOf(
                PermissionDefinition(
                    OrdersPermissions.CREATE_VISITS,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.FRONT_DESK, StandardRole.PHLEBOTOMIST, StandardRole.LAB_ADMIN),
                ),
                // Work done on paper during an outage is entered by the desk, and reviewed by the lab admin (ADR-092).
                PermissionDefinition(
                    OrdersPermissions.BACK_ENTER,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.FRONT_DESK, StandardRole.LAB_ADMIN),
                ),
                PermissionDefinition(
                    OrdersPermissions.REVIEW_BACK_ENTRIES,
                    setOf(Purpose.CARE, Purpose.QUALITY),
                    setOf(StandardRole.LAB_ADMIN),
                ),
                PermissionDefinition(
                    OrdersPermissions.CORRECT_VISITS,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.FRONT_DESK, StandardRole.LAB_ADMIN),
                ),
                // A visit moves to another patient only with approval, which this permission is (ADR-141).
                PermissionDefinition(
                    OrdersPermissions.MOVE_VISITS,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.LAB_ADMIN, StandardRole.SIGNATORY),
                ),
                // A test with all its values is cancelled only with approval, which this permission is (ADR-100).
                PermissionDefinition(
                    OrdersPermissions.CANCEL_TESTS,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.FRONT_DESK, StandardRole.LAB_ADMIN, StandardRole.SIGNATORY),
                ),
                PermissionDefinition(
                    OrdersPermissions.CANCEL_RESULTED_TESTS,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.LAB_ADMIN, StandardRole.SIGNATORY),
                ),
                PermissionDefinition(
                    OrdersPermissions.ATTACH_PRESCRIPTIONS,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.FRONT_DESK, StandardRole.PHLEBOTOMIST, StandardRole.LAB_ADMIN),
                ),
                PermissionDefinition(
                    OrdersPermissions.SEND_OUT,
                    setOf(Purpose.CARE),
                    setOf(StandardRole.TECHNOLOGIST, StandardRole.SIGNATORY, StandardRole.LAB_ADMIN),
                ),
                PermissionDefinition(OrdersPermissions.MANAGE_REFERENCE_LABS, setOf(Purpose.CARE), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(
                    OrdersPermissions.VIEW_VISITS,
                    setOf(Purpose.CARE, Purpose.BILLING, Purpose.QUALITY),
                    StandardRole.entries.toSet(),
                    support = true,
                ),
            ),
        )

    /**
     * What plans include of the orders module (plan §5.2, §5.3): visits are part of the LIS, and
     * each plan includes a number of visits a month, above which each is billed, never refused.
     */
    @Bean
    fun ordersEntitlements(): EntitlementSet =
        EntitlementSet(
            "orders",
            features = listOf(FeatureDefinition(OrdersFeatures.VISITS, "Visits and the tests ordered at them")),
            limits = listOf(LimitDefinition(OrdersFeatures.MONTHLY_VISITS, "Patient visits a month; each one above is billed")),
        )
}

/** The orders module's features and limits. Every LIS plan includes [VISITS]; Comply doesn't (plan §5.3). */
internal object OrdersFeatures {
    const val VISITS = "orders.visits"
    const val MONTHLY_VISITS = "orders.monthly-visits"
}

internal object OrdersPermissions {
    const val CREATE_VISITS = "orders.visit.create"
    const val CORRECT_VISITS = "orders.visit.correct"
    const val MOVE_VISITS = "orders.visit.move"
    const val CANCEL_TESTS = "orders.visit.cancel-tests"
    const val CANCEL_RESULTED_TESTS = "orders.visit.cancel-resulted-tests"
    const val BACK_ENTER = "orders.visit.back-enter"
    const val REVIEW_BACK_ENTRIES = "orders.back-entry.review"
    const val VIEW_VISITS = "orders.visit.view"
    const val ATTACH_PRESCRIPTIONS = "orders.prescription.attach"
    const val SEND_OUT = "orders.send-out.manage"
    const val MANAGE_REFERENCE_LABS = "orders.reference-lab.manage"
}
