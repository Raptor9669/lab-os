package com.labos.billing.internal

import com.labos.platform.EntitlementSet
import com.labos.platform.FeatureDefinition
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionSet
import com.labos.platform.Purpose
import com.labos.platform.StandardRole
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration(proxyBeanMethods = false)
internal class BillingConfiguration {
    /**
     * Who bills (implementation guide §8.4, ADR-040, ADR-053). Those who quote bill visits, take
     * payments, see bills and ask for discounts: the desk, accounts and the admin. Accounts and the
     * admin approve discounts above others' limits, within their own. Billers ask for refunds;
     * accounts and the admin approve them (ADR-055). Whoever takes payments closes their own day;
     * accounts and the admin see every close (ADR-056), and record payers' cheques, transfers and the
     * tax deducted from them (ADR-136), and work from the registers (ADR-137). Only the admin sets bill prefixes and what bills
     * say of the lab (ADR-135).
     */
    @Bean
    fun billingPermissions(): PermissionSet {
        val billers = setOf(StandardRole.FRONT_DESK, StandardRole.ACCOUNTS, StandardRole.LAB_ADMIN)
        return PermissionSet(
            "billing",
            listOf(
                PermissionDefinition(BillingPermissions.CREATE_BILLS, setOf(Purpose.BILLING), billers),
                PermissionDefinition(BillingPermissions.VIEW_BILLS, setOf(Purpose.BILLING), billers, support = true),
                PermissionDefinition(BillingPermissions.TAKE_PAYMENTS, setOf(Purpose.BILLING), billers),
                PermissionDefinition(BillingPermissions.MANAGE_PREFIXES, setOf(Purpose.BILLING), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(BillingPermissions.MANAGE_WORDING, setOf(Purpose.BILLING), setOf(StandardRole.LAB_ADMIN)),
                PermissionDefinition(BillingPermissions.REQUEST_DISCOUNTS, setOf(Purpose.BILLING), billers),
                PermissionDefinition(
                    BillingPermissions.APPROVE_DISCOUNTS,
                    setOf(Purpose.BILLING),
                    setOf(StandardRole.ACCOUNTS, StandardRole.LAB_ADMIN),
                ),
                PermissionDefinition(BillingPermissions.REQUEST_REFUNDS, setOf(Purpose.BILLING), billers),
                PermissionDefinition(
                    BillingPermissions.VIEW_CLOSES,
                    setOf(Purpose.BILLING),
                    setOf(StandardRole.ACCOUNTS, StandardRole.LAB_ADMIN),
                    support = true,
                ),
                PermissionDefinition(
                    BillingPermissions.CLOSE_FOR_OTHERS,
                    setOf(Purpose.BILLING),
                    setOf(StandardRole.ACCOUNTS, StandardRole.LAB_ADMIN),
                ),
                PermissionDefinition(
                    BillingPermissions.VIEW_REGISTERS,
                    setOf(Purpose.BILLING),
                    setOf(StandardRole.ACCOUNTS, StandardRole.LAB_ADMIN),
                ),
                PermissionDefinition(
                    BillingPermissions.MANAGE_RECEIPTS,
                    setOf(Purpose.BILLING),
                    setOf(StandardRole.ACCOUNTS, StandardRole.LAB_ADMIN),
                ),
                PermissionDefinition(
                    BillingPermissions.APPROVE_REFUNDS,
                    setOf(Purpose.BILLING),
                    setOf(StandardRole.ACCOUNTS, StandardRole.LAB_ADMIN),
                ),
            ),
        )
    }

    /** What plans include of the billing module (plan §5.3): Bills of Supply are part of the LIS. */
    @Bean
    fun billingEntitlements(): EntitlementSet =
        EntitlementSet(
            "billing",
            features =
                listOf(
                    FeatureDefinition(
                        BillingFeatures.BILLS,
                        "Bills of Supply for visits, and payments by cash, UPI, card, bank transfer and cheque",
                    ),
                ),
        )
}

/** The billing module's features. Every LIS plan includes [BILLS]; Comply doesn't (plan §5.3). */
internal object BillingFeatures {
    const val BILLS = "billing.bills"
}

internal object BillingPermissions {
    const val CREATE_BILLS = "billing.bill.create"
    const val VIEW_BILLS = "billing.bill.view"
    const val TAKE_PAYMENTS = "billing.payment.create"
    const val MANAGE_PREFIXES = "billing.prefix.manage"
    const val MANAGE_WORDING = "billing.wording.manage"
    const val REQUEST_DISCOUNTS = "billing.discount.request"
    const val APPROVE_DISCOUNTS = "billing.discount.approve"
    const val REQUEST_REFUNDS = "billing.refund.request"
    const val APPROVE_REFUNDS = "billing.refund.approve"
    const val MANAGE_RECEIPTS = "billing.payer-receipt.manage"
    const val VIEW_REGISTERS = "billing.register.view"
    const val VIEW_CLOSES = "billing.close.view"
    const val CLOSE_FOR_OTHERS = "billing.close.manage"
}
