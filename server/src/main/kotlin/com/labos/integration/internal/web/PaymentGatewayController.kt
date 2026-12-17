package com.labos.integration.internal.web

import com.labos.integration.internal.app.ConnectedGateway
import com.labos.integration.internal.app.GatewayForm
import com.labos.integration.internal.app.GatewaySettings
import com.labos.integration.internal.app.IntegrationPermissions
import com.labos.integration.internal.app.PaymentGateways
import com.labos.integration.internal.domain.PaymentProvider
import com.labos.integration.internal.web.api.PaymentGatewayApi
import com.labos.integration.internal.web.api.model.ConnectedPaymentGateway
import com.labos.integration.internal.web.api.model.PaymentGatewayConnection
import com.labos.integration.internal.web.api.model.PaymentGatewaySettings
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.TenantContext
import com.labos.platform.TenantReference
import com.labos.platform.atUtc
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import com.labos.integration.internal.web.api.model.PaymentProvider as PaymentProviderView

@RestController
internal class PaymentGatewayController(
    private val gateways: PaymentGateways,
) : PaymentGatewayApi {
    @Requires(IntegrationPermissions.MANAGE_PAYMENT_GATEWAY, Purpose.BILLING)
    override fun getPaymentGateway(): ResponseEntity<PaymentGatewaySettings> = ResponseEntity.ok(gateways.settings().toView())

    @Requires(IntegrationPermissions.MANAGE_PAYMENT_GATEWAY, Purpose.BILLING)
    override fun connectPaymentGateway(paymentGatewayConnection: PaymentGatewayConnection): ResponseEntity<PaymentGatewaySettings> {
        val form =
            GatewayForm(
                provider = PaymentProvider.fromCode(paymentGatewayConnection.provider.value),
                payeeVpa = paymentGatewayConnection.payeeVpa,
                payeeName = paymentGatewayConnection.payeeName,
                secrets = paymentGatewayConnection.secrets,
            )
        return ResponseEntity.ok(gateways.connect(form).toView())
    }

    @Requires(IntegrationPermissions.MANAGE_PAYMENT_GATEWAY, Purpose.BILLING)
    override fun disconnectPaymentGateway(): ResponseEntity<Unit> {
        gateways.disconnect()
        return ResponseEntity.noContent().build()
    }

    private fun GatewaySettings.toView(): PaymentGatewaySettings =
        PaymentGatewaySettings(
            connected = connected?.toView(),
            providers = providers.sortedBy { it.code }.map { PaymentProviderView.forValue(it.code) },
        )

    private fun ConnectedGateway.toView(): ConnectedPaymentGateway =
        ConnectedPaymentGateway(
            provider = PaymentProviderView.forValue(provider.code),
            payeeVpa = payee.vpa,
            payeeName = payee.name,
            connectedAt = connectedAt.atUtc(),
            connectedBy = connectedBy,
            webhookPath = PaymentWebhookController.pathFor(TenantReference.of(TenantContext.current(), id)),
        )
}
