package com.labos.billing.internal.app

import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.RegisterRepository
import com.labos.billing.internal.domain.AgeingEntry
import com.labos.billing.internal.domain.BillEntry
import com.labos.billing.internal.domain.DiscountEntry
import com.labos.billing.internal.domain.InvalidRegisterPeriod
import com.labos.billing.internal.domain.MoneyEntry
import com.labos.billing.internal.domain.RefundEntry
import com.labos.billing.internal.domain.RegisterPeriod
import com.labos.billing.internal.domain.RegisterTooLong
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.platform.todayInIst
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

/** A register's entries, with the names of the staff they name. */
internal data class Register<T>(
    val entries: List<T>,
    val staffNames: Map<UserId, String> = emptyMap(),
)

/** What payers owe by age, as it stands on [asOf]. */
internal data class DuesAgeing(
    val asOf: LocalDate,
    val entries: List<AgeingEntry>,
)

/**
 * The registers a lab's accountant works from (REQ-BILL-021, ADR-137): a site's bills, discounts and
 * refunds over up to 31 days, whole or not at all, and what payers owe by age. They read what billing
 * already holds, and change nothing. A register names every patient billed, so each reading of one is
 * audited, as a report's is.
 */
@Service
internal class FindRegisters(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val registers: RegisterRepository,
    private val names: StaffNames,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun bills(
        site: SiteId,
        period: RegisterPeriod,
    ): Register<BillEntry> {
        check(site, period)
        val entries = whole { registers.bills(site, period, it) }
        viewed("bills", site, period, entries.size)
        return Register(entries)
    }

    @Transactional
    fun discounts(
        site: SiteId,
        period: RegisterPeriod,
    ): Register<DiscountEntry> {
        check(site, period)
        val entries = whole { registers.discounts(site, period, it) }
        viewed("discounts", site, period, entries.size)
        return Register(entries, named(entries.flatMap { listOf(it.requestedBy, it.approvedBy) }))
    }

    @Transactional
    fun refunds(
        site: SiteId,
        period: RegisterPeriod,
    ): Register<RefundEntry> {
        check(site, period)
        val entries = whole { registers.refunds(site, period, it) }
        viewed("refunds", site, period, entries.size)
        return Register(entries, named(entries.flatMap { listOf(it.requestedBy, it.approvedBy) }))
    }

    /** Every movement of money, to be checked against the bank, the UPI app and the card machine (ADR-139). */
    @Transactional
    fun money(
        site: SiteId,
        period: RegisterPeriod,
    ): Register<MoneyEntry> {
        check(site, period)
        val entries = whole { registers.money(site, period, it) }
        viewed("money", site, period, entries.size)
        return Register(entries, named(entries.map { it.by }))
    }

    /** What is due now at [site], or at every site the staff member sees registers of, by payer and age. */
    @Transactional(readOnly = true)
    fun ageing(site: SiteId?): DuesAgeing {
        allowed()
        val visible = sites.all().map { it.id }.filter { (site == null || it == site) && visible(it) }
        if (site != null && visible.isEmpty()) throw ResourceNotFound("site")
        val today = clock.todayInIst()
        return DuesAgeing(today, registers.ageing(visible, today))
    }

    private fun check(
        site: SiteId,
        period: RegisterPeriod,
    ) {
        allowed()
        if (sites.find(site) == null || !visible(site)) throw ResourceNotFound("site")
        period.problems(clock.todayInIst()).takeIf { it.isNotEmpty() }?.let { throw InvalidRegisterPeriod(it) }
    }

    /** Every entry [read] finds, or a refusal when there are more than one answer holds. */
    private fun <T> whole(read: (Int) -> List<T>): List<T> =
        read(MAX_ENTRIES + 1).also {
            if (it.size >
                MAX_ENTRIES
            ) {
                throw RegisterTooLong()
            }
        }

    private fun viewed(
        register: String,
        site: SiteId,
        period: RegisterPeriod,
        entries: Int,
    ) {
        auditLog.record(
            AuditEntry(
                "billing.register.viewed",
                "platform.site",
                site.value,
                Purpose.BILLING,
                detail =
                    mapOf(
                        "register" to register,
                        "from" to period.from.toString(),
                        "until" to period.until.toString(),
                        "entries" to entries,
                    ),
            ),
        )
    }

    private fun named(people: List<UserId?>): Map<UserId, String> =
        people.filterNotNull().toSet().let { if (it.isEmpty()) emptyMap() else names.of(it) }

    private fun visible(site: SiteId): Boolean = policy.allows(BillingPermissions.VIEW_REGISTERS, site)

    private fun allowed() {
        entitlements.requireReadable(BillingFeatures.BILLS)
        policy.require(BillingPermissions.VIEW_REGISTERS, Purpose.BILLING)
    }

    private companion object {
        const val MAX_ENTRIES = 10_000
    }
}
