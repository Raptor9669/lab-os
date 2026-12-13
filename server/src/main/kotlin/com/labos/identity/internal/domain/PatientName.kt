package com.labos.identity.internal.domain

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

    companion object {
        const val MAX_LENGTH = 200

        /**
         * Letters and marks of any script, the joiners some Indic spellings need, spaces, and
         * . ' - as in "R. K. D'Souza-Rao". No digits, so no number can hide in a name.
         */
        private val ALLOWED = Regex("""^\p{L}[\p{L}\p{M}\u200C\u200D .'’-]*$""")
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
