package com.labos.integration.internal.app

import com.labos.platform.ApplicationProblem
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

/** The gateway connection can't be taken; each field says why. */
internal class InvalidPaymentGateway(
    errors: List<FieldError>,
) : InvalidInput("INTEGRATION_PAYMENT_GATEWAY_INVALID", "The payment gateway can't be connected", errors)

/** A webhook not signed by the gateway for the account it names: 401, and nothing of it is read. */
internal class WebhookSignatureInvalid :
    ApplicationProblem("INTEGRATION_WEBHOOK_SIGNATURE_INVALID", "The webhook's signature isn't the gateway's", UNAUTHORIZED) {
    private companion object {
        const val UNAUTHORIZED = 401
    }
}

/** A signed webhook whose body isn't an event the gateway's adapter can read. */
internal class WebhookInvalid(
    errors: List<FieldError> = emptyList(),
) : InvalidInput("INTEGRATION_WEBHOOK_INVALID", "The webhook isn't an event Lab OS can read", errors)
