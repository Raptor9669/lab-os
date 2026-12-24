package com.labos.identity.internal.domain

import com.ibm.icu.text.BreakIterator
import com.ibm.icu.util.ULocale
import java.util.Locale

/**
 * A patient's name as entered, in any script, with its script and the normalised forms matching
 * uses (implementation guide §22.7). A single name is a whole name: many people have only one.
 */
data class PatientName(
    val asEntered: String,
    /** ISO 15924: Latn, Deva and so on. */
    val script: String,
    val latin: String,
    val key: String,
) {
    /** Every form of every word of the name, which name search finds the patient by. */
    val tokens: Set<String> get() = NameNormaliser.normalise(asEntered).tokens

    /**
     * The first letter of each word, in the name's own script, such as `R. K. D.` or `रा. श.`: who
     * a page is about, for a page that mustn't show the whole name (ADR-031). A letter is a whole
     * grapheme, so a Devanagari letter keeps its vowel sign. At most [MAX_INITIALS].
     */
    val initials: String
        get() =
            asEntered
                .split(' ')
                .map { it.trimStart('.', '\'', '’', '-') }
                .filter { it.isNotEmpty() }
                .take(MAX_INITIALS)
                .joinToString(" ") { word -> firstGrapheme(word).uppercase(Locale.ROOT) + "." }

    companion object {
        const val MAX_LENGTH = 200
        const val MAX_INITIALS = 4

        /**
         * Letters and marks of any script, the joiners some Indic spellings need, spaces, and
         * . ' - as in "R. K. D'Souza-Rao", and one slash as in "B/O Sunita Devi", which labels a newborn by
         * their mother (ADR-148). No digits, so no number can hide in a name.
         */
        private val ALLOWED = Regex("""^\p{L}[\p{L}\p{M}\u200C\u200D .'’-]*(?:/\p{L}[\p{L}\p{M}\u200C\u200D .'’-]*)?$""")
        private val SPACES = Regex("""\s+""")

        fun of(entered: String): PatientName {
            val name = entered.trim().replace(SPACES, " ")
            if (name.length > MAX_LENGTH || !ALLOWED.matches(name)) throw InvalidPatientName()
            val normalised = NameNormaliser.normalise(name)
            if (normalised.key.isEmpty()) throw InvalidPatientName()
            return PatientName(name, normalised.script, normalised.latin, normalised.key)
        }
    }
}

private fun firstGrapheme(word: String): String {
    val graphemes = BreakIterator.getCharacterInstance(ULocale.ROOT)
    graphemes.setText(word)
    return word.substring(0, graphemes.next())
}
