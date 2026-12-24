package com.labos.billing.internal.web

import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.FindRegisters
import com.labos.billing.internal.domain.RegisterPatient
import com.labos.billing.internal.domain.RegisterPeriod
import com.labos.billing.internal.web.api.RegistersApi
import com.labos.billing.internal.web.api.model.BillRegister
import com.labos.billing.internal.web.api.model.BillRegisterEntry
import com.labos.billing.internal.web.api.model.BillStatus
import com.labos.billing.internal.web.api.model.DiscountRegister
import com.labos.billing.internal.web.api.model.DiscountRegisterEntry
import com.labos.billing.internal.web.api.model.DuesAgeingEntry
import com.labos.billing.internal.web.api.model.MoneyRegister
import com.labos.billing.internal.web.api.model.MoneyRegisterEntry
import com.labos.billing.internal.web.api.model.PaymentMethod
import com.labos.billing.internal.web.api.model.RefundKind
import com.labos.billing.internal.web.api.model.RefundRegister
import com.labos.billing.internal.web.api.model.RefundRegisterEntry
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.atUtc
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID
import com.labos.billing.internal.web.api.model.DuesAgeing as DuesAgeingView
import com.labos.billing.internal.web.api.model.RegisterPatient as RegisterPatientView

/** The accountant's registers (contract: contracts/openapi/billing/billing.yaml, ADR-137). */
@RestController
internal class RegisterController(
    private val registers: FindRegisters,
) : RegistersApi {
    @Requires(BillingPermissions.VIEW_REGISTERS, Purpose.BILLING)
    override fun getBillRegister(
        siteId: UUID,
        from: LocalDate,
        until: LocalDate,
    ): ResponseEntity<BillRegister> =
        ResponseEntity.ok(
            BillRegister(
                registers.bills(SiteId(siteId), RegisterPeriod(from, until)).entries.map {
                    BillRegisterEntry(
                        billId = it.billId.value,
                        number = it.number,
                        issuedAt = it.issuedAt.atUtc(),
                        patient = it.patient.toView(),
                        subtotalPaise = it.subtotal.value,
                        discountPaise = it.discount.value,
                        totalPaise = it.total.value,
                        duePaise = it.due.value,
                        status = if (it.cancelledAt != null) BillStatus.CANCELLED else BillStatus.ISSUED,
                        cancelledAt = it.cancelledAt?.atUtc(),
                        rateCard = it.rateCardName,
                        clientGstin = it.clientGstin,
                    )
                },
            ),
        )

    @Requires(BillingPermissions.VIEW_REGISTERS, Purpose.BILLING)
    override fun getDiscountRegister(
        siteId: UUID,
        from: LocalDate,
        until: LocalDate,
    ): ResponseEntity<DiscountRegister> {
        val register = registers.discounts(SiteId(siteId), RegisterPeriod(from, until))
        return ResponseEntity.ok(
            DiscountRegister(
                register.entries.map {
                    DiscountRegisterEntry(
                        visitNumber = it.visitNumber,
                        approvedAt = it.approvedAt.atUtc(),
                        subtotalPaise = it.subtotal.value,
                        amountPaise = it.amount.value,
                        reason = it.reason,
                        billNumber = it.billNumber,
                        percent = it.percent,
                        requestedBy = register.staffNames[it.requestedBy],
                        approvedBy = it.approvedBy?.let(register.staffNames::get),
                    )
                },
            ),
        )
    }

    @Requires(BillingPermissions.VIEW_REGISTERS, Purpose.BILLING)
    override fun getRefundRegister(
        siteId: UUID,
        from: LocalDate,
        until: LocalDate,
    ): ResponseEntity<RefundRegister> {
        val register = registers.refunds(SiteId(siteId), RegisterPeriod(from, until))
        return ResponseEntity.ok(
            RefundRegister(
                register.entries.map { entry ->
                    RefundRegisterEntry(
                        issuedAt = entry.issuedAt.atUtc(),
                        of = entry.of,
                        patient = entry.patient.toView(),
                        amountPaise = entry.amount.value,
                        kind = RefundKind.forValue(entry.kind.code),
                        reason = entry.reason,
                        number = entry.number,
                        billId = entry.billId?.value,
                        advanceId = entry.advanceId?.value,
                        method = entry.method?.let { PaymentMethod.forValue(it.code) },
                        requestedBy = register.staffNames[entry.requestedBy],
                        approvedBy = entry.approvedBy?.let(register.staffNames::get),
                    )
                },
            ),
        )
    }

    @Requires(BillingPermissions.VIEW_REGISTERS, Purpose.BILLING)
    override fun getMoneyRegister(
        siteId: UUID,
        from: LocalDate,
        until: LocalDate,
    ): ResponseEntity<MoneyRegister> {
        val register = registers.money(SiteId(siteId), RegisterPeriod(from, until))
        return ResponseEntity.ok(
            MoneyRegister(
                register.entries.map {
                    MoneyRegisterEntry(
                        at = it.at.atUtc(),
                        kind = MoneyRegisterEntry.Kind.forValue(it.kind.code),
                        of = it.of,
                        patient = it.patient.toView(),
                        method = PaymentMethod.forValue(it.method.code),
                        amountPaise = it.amount,
                        reference = it.reference,
                        payer = it.payer,
                        by = it.by?.let(register.staffNames::get),
                    )
                },
            ),
        )
    }

    @Requires(BillingPermissions.VIEW_REGISTERS, Purpose.BILLING)
    override fun getDuesAgeing(siteId: UUID?): ResponseEntity<DuesAgeingView> {
        val ageing = registers.ageing(siteId?.let(::SiteId))
        return ResponseEntity.ok(
            DuesAgeingView(
                asOf = ageing.asOf,
                items =
                    ageing.entries.map {
                        DuesAgeingEntry(
                            count = it.count,
                            upTo30Paise = it.upTo30.value,
                            upTo60Paise = it.upTo60.value,
                            upTo90Paise = it.upTo90.value,
                            over90Paise = it.over90.value,
                            totalPaise = it.total.value,
                            rateCard = it.rateCardName,
                        )
                    },
            ),
        )
    }
}

private fun RegisterPatient.toView(): RegisterPatientView = RegisterPatientView(number = number, fullName = name)
