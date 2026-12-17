package com.labos.integration.internal.app

import com.labos.integration.internal.adapters.GatewayCredentials
import com.labos.integration.internal.adapters.PaymentGatewayAdapter
import com.labos.integration.internal.domain.PaymentAccount
import com.labos.integration.internal.domain.PaymentProvider
import com.labos.platform.TenantSecrets
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue

/** Each account's adapter, and its secrets sealed and opened with the lab's keyset (ADR-061). */
@Component
internal class GatewayAccounts(
    adapters: List<PaymentGatewayAdapter>,
    private val secrets: TenantSecrets,
    private val mapper: JsonMapper,
) {
    private val adapters: Map<PaymentProvider, PaymentGatewayAdapter> = adapters.associateBy { it.provider }

    init {
        check(this.adapters.size == adapters.size) { "Two adapters for one payment gateway" }
    }

    fun adapterFor(provider: PaymentProvider): PaymentGatewayAdapter =
        checkNotNull(adapters[provider]) { "There is no adapter for the ${provider.code} gateway" }

    fun seal(
        values: Map<String, String>,
        context: String,
    ): ByteArray = secrets.seal(mapper.writeValueAsBytes(values), context)

    fun credentialsOf(account: PaymentAccount): GatewayCredentials =
        GatewayCredentials(account.payee, mapper.readValue(secrets.open(account.sealedSecrets, account.secretsContext)))
}
