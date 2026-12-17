package com.labos.platform.internal.app

import com.labos.platform.ApplicationProblem
import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder

/** The rules for shared PCs and the PINs people switch back with on them (ADR-060, guide §8.3). */
internal object SharedDeviceTerms {
    const val MAX_NAME = 60

    /** Wrong PINs that lock a shift's PIN until its owner signs in fully again. */
    const val MAX_TRIES = 5

    private const val PIN_LENGTH = 6
    private val PIN_FORMAT = Regex("^[0-9]{$PIN_LENGTH}$")

    // OWASP's Argon2id parameters: 19 MiB of memory, 2 passes, 1 lane; a 16-byte salt and a 32-byte hash.
    private const val SALT_BYTES = 16
    private const val HASH_BYTES = 32
    private const val PARALLELISM = 1
    private const val MEMORY_KIB = 19_456
    private const val ITERATIONS = 2

    /** Hashes and checks PINs. Spring Security's encoder writes the parameters into each hash. */
    val pins = Argon2PasswordEncoder(SALT_BYTES, HASH_BYTES, PARALLELISM, MEMORY_KIB, ITERATIONS)

    /** The name a PC is listed by, trimmed, or the reason it can't be one. */
    fun name(entered: String): Pair<String?, String?> {
        val name = entered.trim()
        return when {
            name.isEmpty() -> null to "NotBlank"
            name.length > MAX_NAME -> null to "Size"
            else -> name to null
        }
    }

    /**
     * Why [pin] can't be a PIN, or null when it can: six digits, not one digit repeated, and not a
     * run up or down such as 123456, the first PINs anyone tries.
     */
    fun pinProblem(pin: String): String? {
        if (!PIN_FORMAT.matches(pin)) return "Format"
        val steps = pin.zipWithNext { a, b -> b - a }.toSet()
        return if (steps == setOf(0) || steps == setOf(1) || steps == setOf(-1)) "Weak" else null
    }
}

/** The request comes from a browser that isn't one of the lab's shared PCs, or from a retired one (401). */
internal class DeviceNotEnrolled :
    ApplicationProblem("PLATFORM_DEVICE_NOT_ENROLLED", "This browser isn't one of the lab's shared PCs", UNAUTHORIZED)

internal class InvalidSharedDevice(
    errors: List<FieldError>,
) : InvalidInput("PLATFORM_DEVICE_INVALID", "The PC can't be enrolled as asked", errors)

internal class InvalidPin(
    reason: String,
) : InvalidInput("PLATFORM_PIN_INVALID", "That PIN can't be used", listOf(FieldError("pin", reason)))

internal class WrongPin : InvalidInput("PLATFORM_PIN_WRONG", "That PIN is wrong", listOf(FieldError("pin", "Wrong")))

internal class PinLocked : BusinessRuleViolation("PLATFORM_PIN_LOCKED", "Too many wrong PINs: sign in fully, then set a PIN again")

internal class PinNeedsFullSignIn :
    BusinessRuleViolation("PLATFORM_PIN_NEEDS_FULL_SIGN_IN", "Only a full sign-in, with password and code, sets a PIN")

private const val UNAUTHORIZED = 401
