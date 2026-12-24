package com.labos.labconnect.agent.analyzers

import com.google.crypto.tink.Aead
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.PredefinedAeadParameters
import com.labos.labconnect.common.OwnerOnly
import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.platform.win32.Win32Exception
import com.sun.jna.platform.win32.WinCrypt
import java.nio.file.Files
import java.nio.file.Path
import java.security.GeneralSecurityException

/** How this PC's operating system keeps the buffer's key from anyone else (ADR-122). */
internal interface KeyProtection {
    fun protect(key: ByteArray): ByteArray

    /** @throws GeneralSecurityException if it was protected by another user or PC, or is damaged. */
    fun unprotect(kept: ByteArray): ByteArray

    companion object {
        /** The protection this PC's operating system offers. */
        fun ofThisPc(): KeyProtection =
            if (System.getProperty("os.name").startsWith("Windows")) WindowsDataProtection else OwnerOnlyProtection
    }
}

/** Windows' DPAPI: only the Windows account the agent runs as, on this PC, can open the key. */
internal object WindowsDataProtection : KeyProtection {
    /** Ties the key to this use, so another program's DPAPI data can't stand in for it. */
    private val ENTROPY = "com.labos.labconnect.buffer".toByteArray()

    override fun protect(key: ByteArray): ByteArray =
        asSecurity { Crypt32Util.cryptProtectData(key, ENTROPY, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN, "Lab Connect", null) }

    override fun unprotect(kept: ByteArray): ByteArray =
        asSecurity { Crypt32Util.cryptUnprotectData(kept, ENTROPY, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN, null) }

    private fun asSecurity(work: () -> ByteArray): ByteArray =
        try {
            work()
        } catch (problem: Win32Exception) {
            throw GeneralSecurityException("Windows couldn't protect or open the key: ${problem.message}", problem)
        }
}

/**
 * Linux and macOS have nothing like DPAPI for a service without a desktop: the key is in a file only
 * the agent's user can read, as the device's own key is, and the disk must be encrypted.
 */
internal object OwnerOnlyProtection : KeyProtection {
    override fun protect(key: ByteArray): ByteArray = key

    override fun unprotect(kept: ByteArray): ByteArray = kept
}

/** The buffer's key: a Tink AES-256-GCM keyset, made on first use and kept in a file under the PC's [KeyProtection]. */
internal object BufferKey {
    init {
        AeadConfig.register()
    }

    /** @throws GeneralSecurityException if the key in [file] can't be opened. */
    fun open(
        file: Path,
        protection: KeyProtection,
    ): Aead {
        val access = InsecureSecretKeyAccess.get()
        val primitives = RegistryConfiguration.get()
        val keyset =
            if (Files.exists(file)) {
                TinkProtoKeysetFormat.parseKeyset(protection.unprotect(Files.readAllBytes(file)), access, primitives)
            } else {
                KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM, primitives).also {
                    OwnerOnly.write(file, protection.protect(TinkProtoKeysetFormat.serializeKeyset(it, access, primitives)))
                }
            }
        return keyset.getPrimitive(primitives, Aead::class.java)
    }
}
