package com.labos.labconnect.signer

import com.labos.connect.protocol.ProtocolCodec
import com.labos.labconnect.common.CredentialFiles
import com.labos.labconnect.common.DeviceCredentials
import com.labos.labconnect.common.OwnerOnly
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

/** Which lab the signing helper is paired with, and where it connects. */
data class HelperSettings(
    /** Where it paired, such as `https://app.example.in`. */
    val server: URI,
    val lab: String,
    val deviceId: UUID,
    val channelUrl: URI,
    val pairedAt: Instant,
)

/** Which PKCS #11 library drives the signatory's token: the one its maker installs with it. */
data class TokenSettings(
    val library: String,
)

/**
 * What the signing helper keeps between runs, in a folder only its user can read (ADR-049): its
 * settings, its key and certificate, the channel's trust when the server gave one, and which
 * library drives the token. Never the token's PIN.
 */
class HelperHome(
    val directory: Path,
) {
    private val codec = ProtocolCodec()
    private val settingsFile = directory.resolve("helper.json")
    private val tokenFile = directory.resolve("token.json")
    private val credentialFiles = CredentialFiles(directory)

    val paired: Boolean get() = Files.exists(settingsFile) && credentialFiles.exist

    fun settings(): HelperSettings = codec.read(Files.readString(settingsFile), HelperSettings::class.java)

    fun credentials(): DeviceCredentials = credentialFiles.load()

    /** Keeps what pairing gave, replacing an earlier pairing. */
    fun paired(
        settings: HelperSettings,
        credentials: DeviceCredentials,
    ) {
        credentialFiles.keep(credentials)
        OwnerOnly.write(settingsFile, codec.write(settings).toByteArray())
    }

    /** Keeps the device's renewed key and certificate. */
    fun save(credentials: DeviceCredentials) = credentialFiles.save(credentials)

    /** The token's library, if one was chosen. */
    fun token(): TokenSettings? = if (Files.exists(tokenFile)) codec.read(Files.readString(tokenFile), TokenSettings::class.java) else null

    fun useToken(token: TokenSettings) {
        OwnerOnly.directory(directory)
        OwnerOnly.write(tokenFile, codec.write(token).toByteArray())
    }
}
