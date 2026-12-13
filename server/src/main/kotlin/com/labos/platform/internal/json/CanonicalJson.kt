package com.labos.platform.internal.json

import org.erdtman.jcs.JsonCanonicalizer
import java.security.MessageDigest

/** RFC 8785 (JCS) canonical JSON: equal content always gives the same bytes, and so the same hash. */
internal object CanonicalJson {
    fun canonicalize(json: String): ByteArray = JsonCanonicalizer(json).encodedUTF8

    /** SHA-256 over the parts in order, skipping null ones. */
    fun sha256(vararg parts: ByteArray?): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        parts.forEach { part -> part?.let(digest::update) }
        return digest.digest()
    }
}
