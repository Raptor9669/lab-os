package com.labos.labconnect.common

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPair
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate

/**
 * Where a device keeps its key and certificate, and the channel's trust when the server gave one,
 * in [directory], open only to the device's user (guide §11.2).
 */
class CredentialFiles(
    private val directory: Path,
) {
    private val keyStoreFile = directory.resolve("device.p12")
    private val trustFile = directory.resolve("channel-trust.pem")

    val exist: Boolean get() = Files.exists(keyStoreFile)

    fun load(): DeviceCredentials {
        val store =
            KeyStore.getInstance(DeviceKeys.STORE_TYPE).apply {
                Files.newInputStream(keyStoreFile).use { load(it, DeviceKeys.PASSWORD) }
            }
        val key = store.getKey(DeviceKeys.ALIAS, DeviceKeys.PASSWORD) as PrivateKey
        val chain = store.getCertificateChain(DeviceKeys.ALIAS).map { it as X509Certificate }
        val trust = if (Files.exists(trustFile)) DeviceKeys.certificates(Files.readString(trustFile)).first() else null
        return DeviceCredentials(KeyPair(chain.first().publicKey, key), chain, trust)
    }

    /** Keeps what enrolment or pairing gave: the key, the certificate and the channel's trust. */
    fun keep(credentials: DeviceCredentials) {
        OwnerOnly.directory(directory)
        save(credentials)
        val trust = credentials.channelTrust
        if (trust == null) Files.deleteIfExists(trustFile) else OwnerOnly.write(trustFile, DeviceKeys.pem(trust).toByteArray())
    }

    /** Keeps the device's renewed key and certificate. */
    fun save(credentials: DeviceCredentials) {
        val bytes = ByteArrayOutputStream().also { DeviceKeys.keyStore(credentials.keys, credentials.chain).store(it, DeviceKeys.PASSWORD) }
        OwnerOnly.write(keyStoreFile, bytes.toByteArray())
    }
}
