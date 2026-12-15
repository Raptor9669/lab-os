package com.labos.labconnect.agent

import com.labos.connect.protocol.ProtocolCodec
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPair
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.UUID

/** Which lab the agent is enrolled with, and where it connects. */
internal data class AgentSettings(
    /** Where it enrolled, such as `https://app.example.in`. */
    val server: URI,
    val lab: String,
    val deviceId: UUID,
    val channelUrl: URI,
    val enrolledAt: Instant,
)

/**
 * What the agent keeps between runs, in a folder only its user can read (guide §11.2): its
 * settings, its key and certificate, the channel's trust when the server gave one, and the jobs
 * it has handled.
 */
internal class AgentHome(
    val directory: Path,
) {
    private val codec = ProtocolCodec()
    private val settingsFile = directory.resolve("agent.json")
    private val keyStoreFile = directory.resolve("device.p12")
    private val trustFile = directory.resolve("channel-trust.pem")

    /** The jobs the agent has handled, so a job sent again isn't printed again. */
    val handledJobsFile: Path = directory.resolve("handled-jobs.jsonl")

    val enrolled: Boolean get() = Files.exists(settingsFile) && Files.exists(keyStoreFile)

    fun settings(): AgentSettings = codec.read(Files.readString(settingsFile), AgentSettings::class.java)

    fun credentials(): DeviceCredentials {
        val store =
            KeyStore.getInstance(DeviceKeys.STORE_TYPE).apply {
                Files.newInputStream(keyStoreFile).use { load(it, DeviceKeys.PASSWORD) }
            }
        val key = store.getKey(DeviceKeys.ALIAS, DeviceKeys.PASSWORD) as PrivateKey
        val chain = store.getCertificateChain(DeviceKeys.ALIAS).map { it as X509Certificate }
        val trust = if (Files.exists(trustFile)) DeviceKeys.certificates(Files.readString(trustFile)).first() else null
        return DeviceCredentials(KeyPair(chain.first().publicKey, key), chain, trust)
    }

    /** Keeps what enrolment gave, replacing an earlier enrolment. */
    fun enrolled(
        settings: AgentSettings,
        credentials: DeviceCredentials,
    ) {
        OwnerOnly.directory(directory)
        save(credentials)
        val trust = credentials.channelTrust
        if (trust == null) Files.deleteIfExists(trustFile) else OwnerOnly.write(trustFile, DeviceKeys.pem(trust).toByteArray())
        Files.deleteIfExists(handledJobsFile)
        OwnerOnly.write(settingsFile, codec.write(settings).toByteArray())
    }

    /** Keeps the device's renewed key and certificate. */
    fun save(credentials: DeviceCredentials) {
        val bytes = ByteArrayOutputStream().also { DeviceKeys.keyStore(credentials.keys, credentials.chain).store(it, DeviceKeys.PASSWORD) }
        OwnerOnly.write(keyStoreFile, bytes.toByteArray())
    }
}
