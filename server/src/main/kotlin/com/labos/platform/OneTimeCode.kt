package com.labos.platform

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.util.HexFormat
import java.util.UUID

/**
 * Six-digit codes sent to a patient's mobile, valid for ten minutes, with five tries
 * (implementation guide §8.7, §15), such as consent's mobile checks and the codes that open a
 * report link. Only a hash is kept: SHA-256 of the check's ID and the code, so the same code on two
 * checks hashes differently. A short-lived, single-use code needs nothing slower.
 */
object OneTimeCode {
    const val DIGITS = 6
    const val MAX_FAILED_ATTEMPTS = 5
    val VALIDITY: Duration = Duration.ofMinutes(10)
    val FORMAT = Regex("^[0-9]{6}$")
    private const val BOUND = 1_000_000
    private val random = SecureRandom()

    fun generate(): String = random.nextInt(BOUND).toString().padStart(DIGITS, '0')

    fun hash(
        checkId: UUID,
        code: String,
    ): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest("$checkId:$code".toByteArray()))

    /** Whether [code] is the one [hash] was made from, compared in constant time. */
    fun matches(
        checkId: UUID,
        code: String,
        hash: String,
    ): Boolean = MessageDigest.isEqual(hash(checkId, code).toByteArray(), hash.toByteArray())
}
