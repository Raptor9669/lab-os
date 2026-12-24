package com.labos.labconnect.agent

import com.labos.connect.protocol.ProtocolCodec
import com.labos.labconnect.agent.analyzers.AnalyzerFiles
import com.labos.labconnect.agent.analyzers.KeyProtection
import com.labos.labconnect.agent.analyzers.OfflineBuffer
import com.labos.labconnect.agent.analyzers.OrderCacheStore
import com.labos.labconnect.common.CredentialFiles
import com.labos.labconnect.common.DeviceCredentials
import com.labos.labconnect.common.OwnerOnly
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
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
 * settings, its key and certificate, the channel's trust when the server gave one, the jobs it
 * has handled, and its analyzers, their order cache and the messages still to go to the cloud.
 */
internal class AgentHome(
    val directory: Path,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val codec = ProtocolCodec()
    private val settingsFile = directory.resolve("agent.json")
    private val credentialFiles = CredentialFiles(directory)

    /** The jobs the agent has handled, so a job sent again isn't printed again. */
    val handledJobsFile: Path = directory.resolve("handled-jobs.jsonl")

    val analyzerFiles = AnalyzerFiles(directory)

    val enrolled: Boolean get() = Files.exists(settingsFile) && credentialFiles.exist

    fun settings(): AgentSettings = codec.read(Files.readString(settingsFile), AgentSettings::class.java)

    fun credentials(): DeviceCredentials = credentialFiles.load()

    /**
     * Keeps what enrolment gave, replacing an earlier enrolment. The earlier device's analyzers and
     * order cache go with it; analyzer messages still to go to the cloud stay, and go once the lab
     * moves their analyzers to this device.
     */
    fun enrolled(
        settings: AgentSettings,
        credentials: DeviceCredentials,
    ) {
        credentialFiles.keep(credentials)
        Files.deleteIfExists(handledJobsFile)
        Files.deleteIfExists(analyzerFiles.analyzers)
        if (Files.exists(analyzerFiles.buffer.database)) {
            OfflineBuffer.open(analyzerFiles.buffer, KeyProtection.ofThisPc(), clock).use { OrderCacheStore(it, clock).clear() }
        }
        OwnerOnly.write(settingsFile, codec.write(settings).toByteArray())
    }

    /** Keeps the device's renewed key and certificate. */
    fun save(credentials: DeviceCredentials) = credentialFiles.save(credentials)
}
