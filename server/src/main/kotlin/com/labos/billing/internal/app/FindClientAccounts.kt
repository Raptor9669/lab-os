package com.labos.billing.internal.app

import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.ClientAccountRepository
import com.labos.billing.internal.domain.AccountDues
import com.labos.billing.internal.domain.ClientAccount
import com.labos.billing.internal.domain.ClientStatement
import com.labos.billing.internal.domain.InvalidRegisterPeriod
import com.labos.billing.internal.domain.RegisterPeriod
import com.labos.billing.internal.domain.RegisterTooLong
import com.labos.platform.AttentionItem
import com.labos.platform.AttentionKind
import com.labos.platform.AttentionSource
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.todayInIst
import com.labos.pricing.Pricing
import com.labos.pricing.RateCardId
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * The accounts of the lab's clients, the payers of its rate cards' bills (REQ-BILL-031, ADR-156): what each owes
 * now, and its statement of a period to send to it. They read what billing already holds and change nothing. A
 * statement names patients, so each reading of one is audited, as a register's is.
 */
@Service
internal class FindClientAccounts(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val pricing: Pricing,
    private val accounts: ClientAccountRepository,
    private val suppliers: BillSuppliers,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** The clients on credit, and any other with something due, at the sites the staff member sees; the most due first. */
    @Transactional(readOnly = true)
    fun list(): List<ClientAccount> {
        allowed()
        val cards = pricing.cards()
        val dues = accounts.dues(sites.all().map { it.id }.filter(::visible), cards)
        return cards
            .map { ClientAccount(it, dues[it.id] ?: AccountDues.NONE) }
            .filter { it.dues.count > 0 || (it.card.onCredit && it.card.active) }
            .sortedByDescending { it.dues.total }
    }

    /** The statement of [card]'s account at [site] over [period], whole or not at all. */
    @Transactional
    fun statement(
        card: RateCardId,
        site: SiteId,
        period: RegisterPeriod,
    ): ClientStatement {
        allowed()
        val supplying = sites.find(site)?.takeIf { visible(it.id) } ?: throw ResourceNotFound("site")
        val client = pricing.card(card) ?: throw ResourceNotFound("rate-card")
        period.problems(clock.todayInIst()).takeIf { it.isNotEmpty() }?.let { throw InvalidRegisterPeriod(it) }
        val entries = accounts.entries(site, client, period, MAX_ENTRIES + 1)
        if (entries.size > MAX_ENTRIES) throw RegisterTooLong()
        val statement =
            ClientStatement(client, suppliers.of(supplying), supplying.name, period, accounts.opening(site, client, period), entries)
        auditLog.record(
            AuditEntry(
                "billing.client-statement.viewed",
                "pricing.rate-card",
                card.value,
                Purpose.BILLING,
                detail =
                    mapOf(
                        "site" to site.value,
                        "from" to period.from.toString(),
                        "until" to period.until.toString(),
                        "entries" to entries.size,
                        "closingPaise" to statement.closing,
                    ),
            ),
        )
        return statement
    }

    private fun visible(site: SiteId): Boolean = policy.allows(BillingPermissions.VIEW_REGISTERS, site)

    private fun allowed() {
        entitlements.requireReadable(BillingFeatures.BILLS)
        policy.require(BillingPermissions.VIEW_REGISTERS, Purpose.BILLING)
    }

    private companion object {
        const val MAX_ENTRIES = 10_000
    }
}

/** The clients who owe more than the limit the lab set for them, for whoever reads the accounts (ADR-150, ADR-156). */
@Component
internal class ClientLimitAttention(
    private val policy: Policy,
    private val entitlements: Entitlements,
    private val accounts: FindClientAccounts,
) : AttentionSource {
    override fun items(): List<AttentionItem> {
        if (!entitlements.includes(BillingFeatures.BILLS) || !policy.allows(BillingPermissions.VIEW_REGISTERS)) return emptyList()
        return listOf(AttentionItem(AttentionKind.CLIENT_OVER_LIMIT, accounts.list().count { it.overLimit }))
    }
}
