package com.labos.integration.internal.app

import com.labos.integration.Payee
import com.labos.integration.internal.db.PaymentAccountRepository
import com.labos.integration.internal.domain.PaymentAccount
import com.labos.integration.internal.domain.PaymentProvider
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaffNames
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** The lab's connected gateway, and the providers it may connect here. */
internal data class GatewaySettings(
    val connected: ConnectedGateway?,
    val providers: Set<PaymentProvider>,
)

internal data class ConnectedGateway(
    val id: UUID,
    val provider: PaymentProvider,
    val payee: Payee,
    val connectedAt: Instant,
    val connectedBy: String?,
)

/** A gateway to connect, with the secrets its provider needs, by name. */
internal data class GatewayForm(
    val provider: PaymentProvider?,
    val payeeVpa: String?,
    val payeeName: String?,
    val secrets: Map<String, String>,
) {
    override fun toString(): String = "GatewayForm(provider=$provider, payeeVpa=$payeeVpa, payeeName=$payeeName)"
}

/**
 * Connects and disconnects the lab's own payment gateway (REQ-INTG-003, ADR-062): one at a time,
 * its secrets sealed for its row and never shown again. Connecting again replaces it.
 */
@Service
internal class PaymentGateways(
    private val policy: Policy,
    private val accounts: PaymentAccountRepository,
    private val gateways: GatewayAccounts,
    private val properties: PaymentsProperties,
    private val staffNames: StaffNames,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun settings(): GatewaySettings {
        policy.require(IntegrationPermissions.MANAGE_PAYMENT_GATEWAY, Purpose.BILLING)
        val account = accounts.connected()
        return GatewaySettings(account?.let(::connectedOf), properties.providers)
    }

    @Transactional
    fun connect(form: GatewayForm): GatewaySettings {
        policy.require(IntegrationPermissions.MANAGE_PAYMENT_GATEWAY, Purpose.BILLING)
        val (provider, payee) = checked(form)
        val user = checkNotNull(ActorContext.current().userId) { "A staff member connects the gateway" }
        val now = clock.nowMicros()
        val replaced = accounts.connected(lock = true)
        replaced?.let { accounts.disconnect(it.id, now, user) }
        val id = Ids.new()
        val sealed =
            gateways.seal(
                form.secrets.filterKeys(gateways.adapterFor(provider).secretNames::contains),
                "integration.payment_account/$id",
            )
        val account = PaymentAccount(id, provider, payee, sealed, now, user, disconnectedAt = null)
        accounts.insert(account)
        auditLog.record(
            AuditEntry(
                "integration.payment-account.connected",
                "integration.payment-account",
                id,
                Purpose.BILLING,
                detail = mapOf("provider" to provider, "replaced" to (replaced != null)),
            ),
        )
        return GatewaySettings(connectedOf(account), properties.providers)
    }

    @Transactional
    fun disconnect() {
        policy.require(IntegrationPermissions.MANAGE_PAYMENT_GATEWAY, Purpose.BILLING)
        val account = accounts.connected(lock = true) ?: throw ResourceNotFound("integration.payment-account")
        accounts.disconnect(account.id, clock.nowMicros(), checkNotNull(ActorContext.current().userId))
        auditLog.record(
            AuditEntry(
                "integration.payment-account.disconnected",
                "integration.payment-account",
                account.id,
                Purpose.BILLING,
                detail = mapOf("provider" to account.provider),
            ),
        )
    }

    /** The provider and payee [form] names, or every reason it can't be connected. */
    private fun checked(form: GatewayForm): Pair<PaymentProvider, Payee> {
        val errors = mutableListOf<FieldError>()
        val provider = form.provider?.takeIf { it in properties.providers }
        if (provider == null) errors += FieldError("provider", if (form.provider == null) "Required" else "Unavailable")
        val vpa = form.payeeVpa?.trim().orEmpty()
        if (!VPA.matches(vpa)) errors += FieldError("payeeVpa", if (vpa.isEmpty()) "Required" else "Format")
        val name = form.payeeName?.trim().orEmpty()
        if (name.isEmpty()) {
            errors += FieldError("payeeName", "Required")
        } else if (name.length >
            MAX_NAME
        ) {
            errors += FieldError("payeeName", "Size")
        }
        provider?.let(gateways::adapterFor)?.secretNames?.forEach { secret ->
            val value = form.secrets[secret]
            when {
                value.isNullOrEmpty() -> errors += FieldError(secret, "Required")
                value.length !in SECRET_LENGTH -> errors += FieldError(secret, "Size")
            }
        }
        if (errors.isNotEmpty()) throw InvalidPaymentGateway(errors)
        return checkNotNull(provider) to Payee(vpa, name)
    }

    private fun connectedOf(account: PaymentAccount): ConnectedGateway =
        ConnectedGateway(
            id = account.id,
            provider = account.provider,
            payee = account.payee,
            connectedAt = account.connectedAt,
            connectedBy = staffNames.of(listOf(account.connectedBy))[account.connectedBy],
        )

    private companion object {
        const val MAX_NAME = 100
        val SECRET_LENGTH = 16..200

        /** A UPI ID, as NPCI forms them: a handle and the payment app's provider. */
        val VPA = Regex("^[A-Za-z0-9._-]{2,100}@[A-Za-z][A-Za-z0-9.-]{1,63}$")
    }
}
