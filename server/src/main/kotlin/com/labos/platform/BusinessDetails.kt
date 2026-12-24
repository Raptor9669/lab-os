package com.labos.platform

/** How the details of a business are written on what the lab prints: its own sites', and its clients'. */
object BusinessDetails {
    const val MAX_ADDRESS = 300
    const val MAX_ADDRESS_LINES = 4

    /**
     * [address] as documents print it: each line trimmed, blank lines dropped, at most
     * [MAX_ADDRESS_LINES] lines and [MAX_ADDRESS] characters; null if it is empty or too long.
     */
    fun address(address: String): String? {
        val lines = address.lines().map { it.trim().replace(SPACES, " ") }.filter { it.isNotEmpty() }
        val joined = lines.joinToString("\n")
        return joined.takeIf { lines.isNotEmpty() && lines.size <= MAX_ADDRESS_LINES && joined.length <= MAX_ADDRESS }
    }

    /**
     * Whether [text] is a regular taxpayer's GSTIN: a state's code, a PAN, the registration's own
     * character, `Z`, and a check character that catches a mistyped one.
     */
    fun isGstin(text: String): Boolean = GSTIN.matches(text) && checkCharacter(text.dropLast(1)) == text.last()

    /** Each character's place in the alphabet, times 1 and 2 in turn, its digits in base 36 added up, taken from the next 36. */
    private fun checkCharacter(body: String): Char {
        val base = GSTIN_ALPHABET.length
        val sum =
            body
                .mapIndexed { index, character -> GSTIN_ALPHABET.indexOf(character) * (index % 2 + 1) }
                .sumOf { it / base + it % base }
        return GSTIN_ALPHABET[(base - sum % base) % base]
    }

    private val SPACES = Regex("\\s+")
    private val GSTIN = Regex("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$")
    private const val GSTIN_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
}
