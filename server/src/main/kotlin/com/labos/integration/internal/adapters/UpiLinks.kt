package com.labos.integration.internal.adapters

import com.labos.integration.Payee
import com.labos.platform.Paise
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** `upi://pay` links as NPCI's UPI linking specification describes them, for an exact amount in rupees. */
internal object UpiLinks {
    fun pay(
        payee: Payee,
        amount: Paise,
        transactionReference: String,
        note: String,
    ): String {
        val rupees = "${amount.value / PAISE_PER_RUPEE}.${(amount.value % PAISE_PER_RUPEE).toString().padStart(2, '0')}"
        return listOf(
            "pa" to payee.vpa,
            "pn" to payee.name,
            "tr" to transactionReference,
            "tn" to note,
            "am" to rupees,
            "cu" to "INR",
        ).joinToString("&", prefix = "upi://pay?") { (key, value) -> "$key=${encoded(value)}" }
    }

    private fun encoded(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")

    private const val PAISE_PER_RUPEE = 100L
}
