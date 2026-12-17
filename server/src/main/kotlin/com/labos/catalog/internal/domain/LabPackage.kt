package com.labos.catalog.internal.domain

import com.labos.platform.FieldError
import java.time.Instant
import java.util.Locale
import java.util.UUID

/** Whether a package can be ordered. A package is retired, never deleted, because visits name it. */
internal enum class PackageStatus(
    val code: String,
) {
    ACTIVE("active"),
    RETIRED("retired"),
    ;

    companion object {
        fun fromCode(code: String): PackageStatus = entries.first { it.code == code }
    }
}

/**
 * A package of the lab's tests, by the lab's own code, which never changes (ADR-052). Its [version]
 * is the optimistic lock: every change moves it on.
 */
internal data class LabPackage(
    val id: UUID,
    val code: String,
    val name: String,
    /** The lab's tests, in the order the package lists them. */
    val tests: List<UUID>,
    val status: PackageStatus,
    val version: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
)

/** A package's name and tests, as the lab admin enters them. */
internal data class PackageSettings(
    val name: String,
    val tests: List<UUID>,
)

/** The rules every package keeps (REQ-CATL-007). */
internal object PackageRules {
    const val MAX_NAME = 80
    const val MIN_TESTS = 2
    const val MAX_TESTS = 30
    const val CODE = "code"
    const val NAME = "name"
    const val TESTS = "testIds"
    private val CODE_FORMAT = Regex("^[A-Z0-9][A-Z0-9-]{0,15}$")

    /** [entered] as a package code: trimmed and in capitals; null when it isn't one. */
    fun code(entered: String): String? = entered.trim().uppercase(Locale.ROOT).takeIf { CODE_FORMAT.matches(it) }

    /**
     * [settings] with the name trimmed, or every reason they break the rules; [orderable] says which
     * of the lab's tests have an active version.
     */
    fun checked(
        settings: PackageSettings,
        orderable: Set<UUID>,
    ): PackageSettings {
        val errors = mutableListOf<FieldError>()
        val name = settings.name.trim()
        if (name.isEmpty()) errors += FieldError(NAME, "Required")
        if (name.length > MAX_NAME) errors += FieldError(NAME, "Size")
        if (settings.tests.size !in MIN_TESTS..MAX_TESTS) errors += FieldError(TESTS, "Size")
        val seen = mutableSetOf<UUID>()
        settings.tests.forEachIndexed { index, test ->
            when {
                !seen.add(test) -> errors += FieldError("$TESTS[$index]", "Duplicate")
                test !in orderable -> errors += FieldError("$TESTS[$index]", "NotOrderable")
            }
        }
        if (errors.isNotEmpty()) throw InvalidPackage(errors)
        return PackageSettings(name, settings.tests)
    }
}
