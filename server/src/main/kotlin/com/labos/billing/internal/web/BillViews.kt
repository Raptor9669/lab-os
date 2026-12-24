package com.labos.billing.internal.web

import com.labos.billing.AdvanceId
import com.labos.billing.internal.app.BillDetails
import com.labos.billing.internal.app.SitePrefix
import com.labos.billing.internal.domain.BillSupplier
import com.labos.billing.internal.domain.Payment
import com.labos.billing.internal.domain.PaymentForm
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.domain.UpiRequest
import com.labos.billing.internal.domain.UpiRequestState
import com.labos.billing.internal.web.api.model.BillClient
import com.labos.billing.internal.web.api.model.BillStatus
import com.labos.billing.internal.web.api.model.NewPayment
import com.labos.platform.Paise
import com.labos.platform.QrCodes
import com.labos.platform.UserId
import com.labos.platform.atUtc
import java.time.Instant
import java.util.UUID
import com.labos.billing.internal.web.api.model.Bill as BillView
import com.labos.billing.internal.web.api.model.BillDiscount as BillDiscountView
import com.labos.billing.internal.web.api.model.BillLine as BillLineView
import com.labos.billing.internal.web.api.model.BillMessage as BillMessageView
import com.labos.billing.internal.web.api.model.BillPackage as BillPackageView
import com.labos.billing.internal.web.api.model.BillPatient as BillPatientView
import com.labos.billing.internal.web.api.model.BillPrefix as BillPrefixView
import com.labos.billing.internal.web.api.model.BillRateCard as BillRateCardView
import com.labos.billing.internal.web.api.model.BillRegistration as BillRegistrationView
import com.labos.billing.internal.web.api.model.BillSite as BillSiteView
import com.labos.billing.internal.web.api.model.BillSupplier as BillSupplierView
import com.labos.billing.internal.web.api.model.BillVisit as BillVisitView
import com.labos.billing.internal.web.api.model.Payment as PaymentView
import com.labos.billing.internal.web.api.model.PaymentMethod as PaymentMethodView
import com.labos.billing.internal.web.api.model.UpiRequest as UpiRequestView
import com.labos.billing.internal.web.api.model.UpiRequestStatus as UpiRequestStatusView

internal fun NewPayment.toForm(): PaymentForm =
    PaymentForm(PaymentMethod.fromCode(method.value), Paise(amountPaise), reference, advanceId?.let(::AdvanceId))

internal fun BillSupplier.toView(): BillSupplierView =
    BillSupplierView(
        legalName = legalName,
        address = address,
        gstin = gstin,
        registration = registration?.let { BillRegistrationView(label = it.label, number = it.number) },
        sacCode = wording.sacCode,
        statement = wording.statement,
    )

internal fun BillDetails.toView(): BillView =
    BillView(
        id = bill.id.value,
        number = bill.number,
        issuedAt = bill.issuedAt.atUtc(),
        issuedBy = bill.issuedBy?.let(staffNames::get),
        supplier = supplier.toView(),
        site = BillSiteView(id = site.id.value, code = site.code, name = site.name),
        visit = BillVisitView(id = bill.visitId.value, number = bill.visitNumber),
        supplementary = bill.supplementary.takeIf { it },
        patient = BillPatientView(id = bill.patientId.value, number = bill.patientNumber, fullName = bill.patientName),
        lines =
            bill.lines.map {
                BillLineView(
                    line = it.line,
                    testCode = it.testCode,
                    testName = it.testName,
                    amountPaise = it.amount?.value,
                    packageLine = it.packageLine,
                )
            },
        packages = bill.packages.map { BillPackageView(line = it.line, code = it.code, name = it.name, amountPaise = it.amount.value) },
        subtotalPaise = bill.subtotal.value,
        discount = bill.discount?.let { BillDiscountView(amountPaise = it.amount.value, reason = it.reason) },
        totalPaise = bill.total.value,
        paidPaise = paid.value,
        refundedPaise = refunded.value,
        creditedPaise = credited.value,
        toBillAgain = toBillAgain.takeIf { it },
        replaces = bill.replaces?.number,
        duePaise = due.value,
        status = if (cancelled) BillStatus.CANCELLED else BillStatus.ISSUED,
        payments = payments.map { it.toView(staffNames, advanceNumbers, receiptReferences) },
        chequeWaiting = chequeWaiting.takeIf { it },
        upiQrAvailable = upiQrAvailable,
        upiWaiting = upiWaiting?.toView(UpiRequestState.WAITING),
        message = message?.let { BillMessageView(channel = BillMessageView.Channel.forValue(it.channel.code), sentAt = it.at.atUtc()) },
        rateCard =
            bill.rateCard?.let {
                BillRateCardView(
                    kind = BillRateCardView.Kind.forValue(it.kind.code),
                    name = it.name,
                    referenceLabel = it.referenceLabel,
                    reference = it.reference,
                    client = it.client?.let { client -> BillClient(client.legalName, client.address, client.gstin) },
                )
            },
    )

private fun Payment.toView(
    staffNames: Map<UserId, String>,
    advanceNumbers: Map<AdvanceId, String>,
    receiptReferences: Map<UUID, String>,
): PaymentView =
    PaymentView(
        id = id.value,
        method = PaymentMethodView.forValue(method.code),
        amountPaise = amount.value,
        reference = reference ?: payerReceiptId?.let(receiptReferences::get),
        advance = advanceId?.let(advanceNumbers::get),
        receivedAt = receivedAt.atUtc(),
        receivedBy = receivedBy?.let(staffNames::get),
        payerReceiptId = payerReceiptId,
        reversedAt = reversedAt?.atUtc(),
        reversible = (reversedAt == null && payerReceiptId == null && method.isReversible).takeIf { it },
    )

internal fun SitePrefix.toView(): BillPrefixView =
    BillPrefixView(
        siteId = site.id.value,
        siteCode = site.code,
        siteName = site.name,
        prefix = prefix?.value,
        fixed = fixed,
        nextNumber = nextNumber,
    )

/** [this] QR as the desk sees it at [now], with its QR drawn. */
internal fun UpiRequest.toView(now: Instant): UpiRequestView = toView(stateAt(now))

private fun UpiRequest.toView(state: UpiRequestState): UpiRequestView =
    UpiRequestView(
        id = id,
        amountPaise = amount.value,
        status = UpiRequestStatusView.forValue(state.code),
        upiUri = upiUri,
        qrCode = QrCodes.svgDataUri(upiUri),
        payeeVpa = payee.vpa,
        payeeName = payee.name,
        requestedAt = requestedAt.atUtc(),
        expiresAt = expiresAt.atUtc(),
        paymentId = paymentId?.value,
    )
