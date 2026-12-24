package com.labos.billing.internal.web

import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.FindClientAccounts
import com.labos.billing.internal.domain.AccountEntry
import com.labos.billing.internal.domain.RegisterPeriod
import com.labos.billing.internal.web.api.ClientAccountsApi
import com.labos.billing.internal.web.api.model.BillClient
import com.labos.billing.internal.web.api.model.ClientAccount
import com.labos.billing.internal.web.api.model.ClientAccountList
import com.labos.billing.internal.web.api.model.ClientStatement
import com.labos.billing.internal.web.api.model.ClientStatementEntry
import com.labos.billing.internal.web.api.model.PaymentMethod
import com.labos.billing.internal.web.api.model.RegisterPatient
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.atUtc
import com.labos.pricing.RateCardClient
import com.labos.pricing.RateCardId
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

/** Clients' accounts and statements (contract: contracts/openapi/billing/billing.yaml, ADR-156). */
@RestController
internal class ClientAccountController(
    private val accounts: FindClientAccounts,
) : ClientAccountsApi {
    @Requires(BillingPermissions.VIEW_REGISTERS, Purpose.BILLING)
    override fun listClientAccounts(): ResponseEntity<ClientAccountList> =
        ResponseEntity.ok(
            ClientAccountList(
                accounts.list().map {
                    ClientAccount(
                        rateCardId = it.card.id.value,
                        rateCard = it.card.name,
                        onCredit = it.card.onCredit,
                        count = it.dues.count,
                        duePaise = it.dues.total.value,
                        overLimit = it.overLimit,
                        client = it.card.client?.toView(),
                        oldestIssuedAt = it.dues.oldestIssuedAt?.atUtc(),
                        creditLimitPaise = it.card.creditLimit?.value,
                    )
                },
            ),
        )

    @Requires(BillingPermissions.VIEW_REGISTERS, Purpose.BILLING)
    override fun getClientStatement(
        rateCardId: UUID,
        siteId: UUID,
        from: LocalDate,
        until: LocalDate,
    ): ResponseEntity<ClientStatement> {
        val statement = accounts.statement(RateCardId(rateCardId), SiteId(siteId), RegisterPeriod(from, until))
        return ResponseEntity.ok(
            ClientStatement(
                rateCardId = statement.card.id.value,
                rateCard = statement.card.name,
                supplier = statement.supplier.toView(),
                siteName = statement.siteName,
                from = statement.period.from,
                until = statement.period.until,
                openingPaise = statement.opening,
                closingPaise = statement.closing,
                items = statement.entries.map { it.toView() },
                client = statement.card.client?.toView(),
            ),
        )
    }

    private fun AccountEntry.toView() =
        ClientStatementEntry(
            at = at.atUtc(),
            kind = ClientStatementEntry.Kind.forValue(kind.code),
            billId = billId.value,
            billNumber = billNumber,
            visitNumber = visitNumber,
            patient = RegisterPatient(number = patient.number, fullName = patient.name),
            amountPaise = amount,
            cardReference = cardReference,
            method = method?.let { PaymentMethod.forValue(it.code) },
            reference = reference,
        )

    private fun RateCardClient.toView() = BillClient(legalName = legalName, address = address, gstin = gstin)
}
