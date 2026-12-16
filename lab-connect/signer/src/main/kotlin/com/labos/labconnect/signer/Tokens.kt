package com.labos.labconnect.signer

import com.labos.connect.protocol.DeclineReason
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Provider
import java.security.ProviderException
import java.security.Security
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.cert.X509Certificate
import java.time.Clock
import javax.security.auth.login.LoginException

/** Why the token didn't do what was asked, as the helper tells the cloud, and the token's words. */
class TokenFailure(
    val reason: DeclineReason,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    /** The token is locked: trying the PIN again won't help. */
    val locked: Boolean get() = generateSequence(cause) { it.cause }.any { it.message.orEmpty().contains("CKR_PIN_LOCKED") }
}

/** The signatory's DSC token, as the signing helper uses it (guide §10.4, ADR-049). */
interface SigningToken {
    /**
     * The certificates on the token that can sign now, each with the CA certificates the token
     * holds for it. Throws [TokenFailure] when there is no token.
     */
    fun certificates(): List<List<X509Certificate>>

    /**
     * Signs each of [data] with the key of [certificate], with SHA-256, once [pin] opens the token.
     * Throws [TokenFailure] when it can't: [DeclineReason.PIN_REFUSED] for a wrong PIN or a locked
     * token, [DeclineReason.CERTIFICATE_NOT_FOUND] when the token holds no key for it.
     */
    fun sign(
        certificate: X509Certificate,
        data: List<ByteArray>,
        pin: CharArray,
    ): List<ByteArray>
}

/**
 * A token reached as a Java key store: a hardware token through its maker's PKCS #11 library, or a
 * key store file. [open] opens the store, logged in with the PIN when it is given; [provider] signs
 * with its keys, or the JDK's providers when null.
 */
class KeyStoreToken(
    private val open: (pin: CharArray?) -> KeyStore,
    private val provider: () -> Provider?,
    private val clock: Clock,
) : SigningToken {
    override fun certificates(): List<List<X509Certificate>> =
        guarded {
            val store = open(null)
            store
                .aliases()
                .toList()
                .filter(store::isKeyEntry)
                .mapNotNull { alias -> store.getCertificateChain(alias)?.map { it as X509Certificate } }
                .filter { chain -> canSign(chain.first()) }
        }

    override fun sign(
        certificate: X509Certificate,
        data: List<ByteArray>,
        pin: CharArray,
    ): List<ByteArray> =
        guarded {
            val store = open(pin)
            val alias =
                store.aliases().toList().firstOrNull { store.isKeyEntry(it) && store.getCertificate(it) == certificate }
                    ?: throw TokenFailure(
                        DeclineReason.CERTIFICATE_NOT_FOUND,
                        "The token holds no key for ${certificate.subjectX500Principal}",
                    )
            val key = store.getKey(alias, pin) as PrivateKey
            val algorithm = algorithmFor(certificate)
            val signing = provider()
            data.map { bytes ->
                val signature = if (signing == null) Signature.getInstance(algorithm) else Signature.getInstance(algorithm, signing)
                signature.initSign(key)
                signature.update(bytes)
                signature.sign()
            }
        }

    /** Valid now, and for signing: digital signature or non-repudiation, as a DSC's is. */
    private fun canSign(certificate: X509Certificate): Boolean {
        val now = clock.instant()
        val usage = certificate.keyUsage
        val forSigning = usage == null || usage[DIGITAL_SIGNATURE] || usage[NON_REPUDIATION]
        return forSigning && !now.isBefore(certificate.notBefore.toInstant()) && now.isBefore(certificate.notAfter.toInstant())
    }

    private fun algorithmFor(certificate: X509Certificate): String =
        when (certificate.publicKey.algorithm) {
            "RSA" -> "SHA256withRSA"

            "EC" -> "SHA256withECDSA"

            else -> throw TokenFailure(
                DeclineReason.TOKEN_FAILED,
                "The token's key is ${certificate.publicKey.algorithm}, which reports aren't signed with",
            )
        }

    private fun <T> guarded(work: () -> T): T =
        try {
            work()
        } catch (failure: TokenFailure) {
            throw failure
        } catch (failure: IOException) {
            throw failed(failure)
        } catch (failure: GeneralSecurityException) {
            throw failed(failure)
        } catch (failure: ProviderException) {
            throw failed(failure)
        }

    private fun failed(failure: Exception): TokenFailure {
        val causes = generateSequence<Throwable>(failure) { it.cause }.toList()
        val text = causes.joinToString(" ") { it.message.orEmpty() }
        val reason =
            when {
                causes.any { it is LoginException || it is UnrecoverableKeyException } || "CKR_PIN" in text -> DeclineReason.PIN_REFUSED
                "CKR_TOKEN_NOT_PRESENT" in text || "CKR_DEVICE_REMOVED" in text -> DeclineReason.NO_TOKEN
                else -> DeclineReason.TOKEN_FAILED
            }
        val message =
            when (reason) {
                DeclineReason.PIN_REFUSED -> "The token refused the PIN"
                DeclineReason.NO_TOKEN -> "No token is plugged in"
                else -> "The token failed: ${failure.message}"
            }
        return TokenFailure(reason, message, failure)
    }

    companion object {
        private const val DIGITAL_SIGNATURE = 0
        private const val NON_REPUDIATION = 1

        /**
         * The hardware token that [library], its maker's PKCS #11 library, drives, in the first slot
         * with a token in it. The library is loaded when the token is first used, and again after a
         * failure, so a token plugged in later is found.
         */
        fun pkcs11(
            library: Path,
            clock: Clock,
        ): KeyStoreToken {
            val provider = Pkcs11Provider(library)
            return KeyStoreToken(provider::open, provider::get, clock)
        }

        /** A key store [file] whose password is the PIN; [password] reads its certificates, which the file keeps under it too. */
        fun file(
            file: Path,
            password: CharArray,
            clock: Clock,
            type: String = "PKCS12",
        ): KeyStoreToken {
            val open = { pin: CharArray? ->
                KeyStore.getInstance(type).apply { Files.newInputStream(file).use { load(it, pin ?: password) } }
            }
            return KeyStoreToken(open, { null }, clock)
        }
    }
}

/**
 * The JDK's PKCS #11 provider for the token [library] drives, in the first slot with a token in it.
 * It is loaded when the token is first used, and again after a failure, so a token plugged in later,
 * or taken out and back, is found.
 */
private class Pkcs11Provider(
    private val library: Path,
) {
    @Volatile
    private var configured: Provider? = null

    fun get(): Provider =
        configured ?: run {
            if (!Files.isRegularFile(library)) throw TokenFailure(DeclineReason.NO_TOKEN, "There is no token library at $library")
            val config =
                """
                --name=LabOSToken
                library=$library
                slotListIndex=0
                """.trimIndent()
            try {
                checkNotNull(Security.getProvider("SunPKCS11")) { "This Java has no PKCS #11 support" }.configure(config)
            } catch (failure: ProviderException) {
                throw TokenFailure(DeclineReason.NO_TOKEN, "No token is plugged in, or its library couldn't start", failure)
            }.also { configured = it }
        }

    /** The token's key store, logged in with [pin] when it is given. */
    fun open(pin: CharArray?): KeyStore =
        try {
            KeyStore.getInstance("PKCS11", get()).apply { load(null, pin) }
        } catch (failure: IOException) {
            throw forgetting(failure)
        } catch (failure: GeneralSecurityException) {
            throw forgetting(failure)
        } catch (failure: ProviderException) {
            throw forgetting(failure)
        }

    /** [failure], once the provider is dropped, unless the token only refused the PIN: it is still there. */
    private fun forgetting(failure: Exception): Exception {
        if (generateSequence<Throwable>(failure) { it.cause }.none { it is LoginException }) configured = null
        return failure
    }
}
