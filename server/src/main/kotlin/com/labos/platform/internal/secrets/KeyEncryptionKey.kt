package com.labos.platform.internal.secrets

import com.google.crypto.tink.Aead
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.TinkJsonProtoKeysetFormat
import com.google.crypto.tink.aead.PredefinedAeadParameters
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** The key that wraps each tenant's keyset (ADR-061). */
internal interface KeyEncryptionKey {
    /** Names the key, so a keyset records which one wrapped it, and keys can be rotated. */
    val reference: String

    val aead: Aead
}

/**
 * A key-encryption key in a file in [directory], made on first use. For development and tests
 * only: the file is in the clear, and production wraps each tenant's keyset with its KMS key.
 * Keeping the key in a file lets secrets sealed on a developer's machine open after a restart.
 */
internal class LocalKeyEncryptionKey(
    directory: Path,
) : KeyEncryptionKey {
    override val reference: String = "local"
    override val aead: Aead

    init {
        val file = directory.resolve(FILE)
        if (!Files.exists(file)) create(directory, file)
        val keyset =
            TinkJsonProtoKeysetFormat.parseKeyset(
                Files.readString(file),
                RegistryConfiguration.get(),
                InsecureSecretKeyAccess.get(),
            )
        aead = keyset.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }

    private fun create(
        directory: Path,
        file: Path,
    ) {
        Files.createDirectories(directory)
        val keyset = KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM, RegistryConfiguration.get())
        // Written whole, then moved into place: a second server starting at once reads one key or the other, never half.
        val written = Files.createTempFile(directory, FILE, ".tmp")
        Files.writeString(
            written,
            TinkJsonProtoKeysetFormat.serializeKeyset(keyset, RegistryConfiguration.get(), InsecureSecretKeyAccess.get()),
        )
        if (!Files.exists(file)) Files.move(written, file, StandardCopyOption.ATOMIC_MOVE) else Files.delete(written)
    }

    private companion object {
        const val FILE = "key-encryption-key.json"
    }
}
