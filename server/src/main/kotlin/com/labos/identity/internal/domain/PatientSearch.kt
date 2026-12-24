package com.labos.identity.internal.domain

import java.util.Base64
import java.util.UUID

/**
 * What the desk typed into the search box, read the way the contract describes: a patient ID
 * finds that patient, a mobile number finds everyone with it, an ABHA number or
 * address finds whoever has it, and anything else is a name.
 */
sealed interface PatientQuery {
    data class ByNumber(
        val number: PatientNumber,
    ) : PatientQuery

    data class ByMobile(
        val mobile: MobileNumber,
    ) : PatientQuery

    data class ByAbhaNumber(
        val number: AbhaNumber,
    ) : PatientQuery

    data class ByAbhaAddress(
        val address: AbhaAddress,
    ) : PatientQuery

    /**
     * A name search: the patients with, for each word typed, a word starting with one of its
     * forms ([wordPrefixes]). Words compare as [NameNormaliser] keys, so the script and the usual
     * spelling variants don't matter. Ranked by how alike the whole [key] and the name are.
     */
    data class ByName(
        val key: String,
        val wordPrefixes: List<Set<String>>,
    ) : PatientQuery

    companion object {
        const val MAX_LENGTH = 100

        /** Bounds the work one search does: each word is an index range to intersect. */
        const val MAX_WORDS = 5

        /** One-letter words narrow a search, but a search of them alone would match too many patients. */
        private const val MIN_LONGEST_WORD = 2

        fun of(entered: String): PatientQuery {
            val text = entered.trim()
            if (text.isEmpty() || text.length > MAX_LENGTH) throw InvalidSearchQuery()
            return PatientNumber.parse(text)?.let(::ByNumber)
                ?: MobileNumber.parse(text)?.let(::ByMobile)
                ?: AbhaNumber.parse(text)?.let(::ByAbhaNumber)
                ?: if ('@' in text) byAbhaAddress(text) else byName(text)
        }

        private fun byAbhaAddress(text: String): PatientQuery = ByAbhaAddress(AbhaAddress.parse(text) ?: throw InvalidSearchQuery())

        private fun byName(text: String): PatientQuery {
            if (text.any(Char::isDigit)) throw InvalidSearchQuery()
            val name = NameNormaliser.normalise(text)
            val words = name.wordForms.map(::withoutCoveredPrefixes).distinct()
            if (words.isEmpty() || words.size > MAX_WORDS || name.key.split(' ').maxOf { it.length } < MIN_LONGEST_WORD) {
                throw InvalidSearchQuery()
            }
            return ByName(name.key, words)
        }

        /** Leaves out forms that a shorter form already covers as a prefix. */
        private fun withoutCoveredPrefixes(forms: Set<String>): Set<String> =
            forms.filterTo(LinkedHashSet()) { form -> forms.none { it != form && form.startsWith(it) } }
    }
}

/**
 * Where the next page of a search starts: after the last result's score and ID, in the order
 * results come (best score first, then ID). Opaque to clients.
 */
data class SearchCursor(
    val score: Double,
    val id: UUID,
) {
    fun encode(): String = Base64.getUrlEncoder().withoutPadding().encodeToString("$VERSION:$score:$id".toByteArray())

    companion object {
        private const val VERSION = "1"
        private const val PARTS = 3

        fun decode(cursor: String): SearchCursor {
            val parts =
                runCatching { String(Base64.getUrlDecoder().decode(cursor)).split(':') }.getOrNull()
                    ?.takeIf { it.size == PARTS && it[0] == VERSION }
                    ?: throw InvalidSearchCursor()
            val score = parts[1].toDoubleOrNull()?.takeIf { it in 0.0..1.0 } ?: throw InvalidSearchCursor()
            val id = runCatching { UUID.fromString(parts[2]) }.getOrNull() ?: throw InvalidSearchCursor()
            return SearchCursor(score, id)
        }
    }
}

/** One page of search results, and where the next one starts if there is one. */
data class PatientPage(
    val items: List<PatientSummary>,
    val next: SearchCursor?,
)
