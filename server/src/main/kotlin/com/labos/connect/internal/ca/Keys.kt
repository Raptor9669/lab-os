package com.labos.connect.internal.ca

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

/** The keys Lab Connect uses: EC on P-256, which the agent makes too (ADR-042). */
object Keys {
    const val CURVE = "secp256r1"

    fun newEcKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(CURVE)) }.generateKeyPair()
}
