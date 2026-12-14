package com.labos.catalog.internal.domain

import java.text.Normalizer
import java.util.Locale

/**
 * Suggests base tests for a lab's test names (REQ-CATL-002): only a name or synonym that is the
 * same, ignoring case, spacing and punctuation, and only when exactly one base test has it.
 * Nothing is guessed; the pathologist approves every mapping anyway.
 */
internal class TestNameMatcher(
    baseTests: Collection<BaseTest>,
) {
    private val byKey: Map<String, Set<String>> =
        baseTests
            .flatMap { test -> (listOf(test.name) + test.synonyms).map { keyOf(it) to test.code } }
            .filter { (key, _) -> key.isNotEmpty() }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.toSet() }

    /** The code of the one base test named [labName], or null when none or several are. */
    fun suggest(labName: String): String? = byKey[keyOf(labName)]?.singleOrNull()

    companion object {
        private val NOT_ALPHANUMERIC = Regex("[^\\p{L}\\p{N}]+")

        /** `"HbA1c  (Glycated Haemoglobin)"` and `"hba1c glycated haemoglobin"` have the same key. */
        fun keyOf(name: String): String =
            Normalizer
                .normalize(name, Normalizer.Form.NFKC)
                .lowercase(Locale.ROOT)
                .replace(NOT_ALPHANUMERIC, " ")
                .trim()
    }
}
