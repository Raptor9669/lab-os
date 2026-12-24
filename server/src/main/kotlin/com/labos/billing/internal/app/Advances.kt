package com.labos.billing.internal.app

import com.labos.billing.AdvanceId
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.AdvanceRepository
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.RefundRepository
import com.labos.billing.internal.domain.Advance
import com.labos.billing.internal.domain.AdvanceForm
import com.labos.billing.internal.domain.AdvanceNumbers
import com.labos.billing.internal.domain.BillSupplier
import com.labos.billing.internal.domain.FinancialYear
import com.labos.billing.internal.domain.InvalidAdvance
import com.labos.billing.internal.domain.NumberedBill
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.domain.SeriesFull
import com.labos.identity.PatientId
import com.labos.identity.PatientRecords
import com.labos.identity.Patients
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteDetails
import com.labos.platform.Sites
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** An advance with what its receipt shows besides: what it has paid, the lab, the site and who took it. */
internal data class AdvanceDetails(
    val advance: Advance,
    val spent: Paise,
    /** What its refunds gave back, or wait to (ADR-055). */
    val refunded: Paise,
    val supplier: BillSupplier,
    val site: SiteDetails,
    val staffNames: Map<UserId, String>,
    /** The cancelled bill its money was moved from; null for money taken at the desk (ADR-139). */
    val fromBill: NumberedBill? = null,
) {
    val left: Paise get() = advance.amount - spent - refunded
}

/**
 * Advances (REQ-BILL-010, ADR-054): money a patient pays at a site before a bill, numbered for the
 * site and financial year, with cash within the legal limit; and the patient's advances, as staff
 * at their sites see them.
 */
@Service
internal class Advances(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val patients: Patients,
    private val sites: Sites,
    private val suppliers: BillSuppliers,
    private val prefixes: SitePrefixes,
    private val bills: BillRepository,
    private val advances: AdvanceRepository,
    private val refunds: RefundRepository,
    private val money: DeskMoney,
    private val names: StaffNames,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun take(form: AdvanceForm): AdvanceDetails {
        allowed(BillingPermissions.TAKE_PAYMENTS)
        val site =
            sites.find(form.siteId)?.takeIf { policy.allows(BillingPermissions.TAKE_PAYMENTS, it.id) } ?: throw ResourceNotFound("site")
        val patient = patients.labels(listOf(form.patientId))[form.patientId] ?: throw ResourceNotFound("patient")
        require(form.method != PaymentMethod.ADVANCE) { "An advance is money" }
        // The site's lock keeps its receipt numbers and prefix true; the patient's, the cash counted.
        bills.lockSite(site.id)
        val payer = money.lockPayer(form.patientId)
        val reference = checked(form, payer)
        val now = clock.nowMicros()
        money.checkDayOpen(site.id, ActorContext.current().userId, now)
        if (form.method == PaymentMethod.CASH) money.checkCashLimit(payer, Paise.ZERO, form.amount, now)
        val prefix = prefixes.forBilling(site)
        val year = FinancialYear.of(now.atZone(IST).toLocalDate())
        // Refused after the number is drawn, the advance rolls back with it, leaving no gap.
        val sequence = advances.nextNumber(site.id, year)
        if (sequence > AdvanceNumbers.MAX_SEQUENCE) throw SeriesFull()
        val advance =
            Advance(
                id = AdvanceId(Ids.new()),
                siteId = site.id,
                number = AdvanceNumbers.of(prefix, year, sequence),
                financialYear = year,
                patientId = form.patientId,
                patientNumber = patient.number,
                patientName = patient.fullName,
                method = form.method,
                amount = form.amount,
                reference = reference,
                receivedAt = now,
                receivedBy = ActorContext.current().userId,
            )
        advances.insert(advance)
        auditLog.record(
            AuditEntry(
                "billing.advance.received",
                "billing.advance",
                advance.id.value,
                Purpose.BILLING,
                detail =
                    mapOf(
                        "number" to advance.number,
                        "patient" to advance.patientId.value,
                        "site" to site.id.value,
                        "method" to advance.method,
                        "amountPaise" to advance.amount.value,
                    ),
            ),
        )
        return details(listOf(advance)).single()
    }

    @Transactional(readOnly = true)
    fun get(id: AdvanceId): AdvanceDetails {
        allowed(BillingPermissions.VIEW_BILLS)
        val advance = advances.find(id)?.takeIf(::visible) ?: throw ResourceNotFound("advance")
        return details(listOf(advance)).single()
    }

    /** [form]'s reference, or every reason the advance can't be taken as asked. */
    private fun checked(
        form: AdvanceForm,
        payer: PatientRecords,
    ): String? {
        val errors = mutableListOf<FieldError>()
        // A merged record takes nothing new: the desk takes the advance on the record kept (ADR-059).
        if (payer.kept != form.patientId) errors += FieldError("patientId", "Merged")
        val (reference, problem) = money.reference(form.method, form.reference)
        if (problem != null) errors += FieldError("reference", problem)
        if (errors.isNotEmpty()) throw InvalidAdvance(errors)
        return reference
    }

    /** The advances of the person [patient] is, on any of their records (ADR-059), at the staff member's sites, newest first. */
    @Transactional(readOnly = true)
    fun ofPatient(patient: PatientId): List<AdvanceDetails> {
        allowed(BillingPermissions.VIEW_BILLS)
        val records = patients.records(patient)?.all ?: setOf(patient)
        return details(advances.ofPatients(records).filter(::visible))
    }

    private fun details(advances: List<Advance>): List<AdvanceDetails> {
        if (advances.isEmpty()) return emptyList()
        val spent = this.advances.spent(advances.map { it.id })
        val refunded = refunds.reserved(advances.map { it.id })
        val siteDetails = advances.map { it.siteId }.distinct().associateWith { checkNotNull(sites.find(it)) { "No site $it" } }
        val staffNames = names.of(advances.mapNotNull { it.receivedBy }.toSet())
        val supplierOf = suppliers.of(siteDetails.values)
        val fromBills = bills.vouchers(advances.mapNotNull { it.fromBill }.toSet())
        return advances.map {
            AdvanceDetails(
                advance = it,
                spent = spent[it.id] ?: Paise.ZERO,
                refunded = refunded[it.id] ?: Paise.ZERO,
                supplier = supplierOf.getValue(it.siteId),
                site = siteDetails.getValue(it.siteId),
                staffNames = staffNames,
                fromBill = it.fromBill?.let { bill -> NumberedBill(bill, fromBills.getValue(bill).number) },
            )
        }
    }

    private fun visible(advance: Advance): Boolean = policy.allows(BillingPermissions.VIEW_BILLS, advance.siteId)

    private fun allowed(permission: String) {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(permission, Purpose.BILLING)
    }
}
