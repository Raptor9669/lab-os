package com.labos.catalog.internal.domain

import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import java.util.Locale
import java.util.UUID

/** Whether a package or panel can be ordered. Either is retired, never deleted, because visits name it. */
internal enum class TestSetStatus(
    val code: String,
) {
    ACTIVE("active"),
    RETIRED("retired"),
    ;

    companion object {
        fun fromCode(code: String): TestSetStatus = entries.first { it.code == code }
    }
}

/** The name and tests of a package or panel, as the lab admin enters them. */
internal data class TestSetSettings(
    val name: String,
    val tests: List<UUID>,
)

/** The rules every package (REQ-CATL-007) and panel (REQ-CATL-015) keeps. */
internal object TestSetRules {
    const val MAX_NAME = 80
    const val MIN_TESTS = 2
    const val MAX_TESTS = 30
    const val CODE = "code"
    const val NAME = "name"
    const val TESTS = "testIds"
    private val CODE_FORMAT = Regex("^[A-Z0-9][A-Z0-9-]{0,15}$")

    /** [entered] as a code: trimmed and in capitals; null when it isn't one. */
    fun code(entered: String): String? = entered.trim().uppercase(Locale.ROOT).takeIf { CODE_FORMAT.matches(it) }

    /**
     * [settings] with the name trimmed, or every reason they break the rules, as the problem
     * [invalid] makes of them; [orderable] says which of the lab's tests have an active version.
     */
    fun checked(
        settings: TestSetSettings,
        orderable: Set<UUID>,
        invalid: (List<FieldError>) -> InvalidInput,
    ): TestSetSettings {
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
        if (errors.isNotEmpty()) throw invalid(errors)
        return TestSetSettings(name, settings.tests)
    }
}
