package com.labos.catalog.internal.domain

/** Checks for the code systems the base catalogue cites. Only the check digit is checked, never meaning. */
internal object Codes {
    private val LOINC = Regex("""^(\d{1,7})-(\d)$""")
    private val SCTID = Regex("""^\d{6,18}$""")

    /** A LOINC code, such as `718-7`, whose last digit is the mod-10 check digit of the rest. */
    fun isLoinc(code: String): Boolean {
        val (body, check) = LOINC.matchEntire(code)?.destructured ?: return false
        val sum =
            body.reversed().withIndex().sumOf { (position, digit) ->
                val value = digit.digitToInt()
                if (position % 2 == 0) (value * 2).let { it / BASE + it % BASE } else value
            }
        return (BASE - sum % BASE) % BASE == check.toInt()
    }

    /** A SNOMED CT concept ID: digits whose last one is the Verhoeff check digit, in the concept partition. */
    fun isSnomedConcept(id: String): Boolean {
        if (!SCTID.matches(id)) return false
        val partition = id.substring(id.length - PARTITION_END, id.length - 1)
        return partition in CONCEPT_PARTITIONS && verhoeffValid(id)
    }

    private fun verhoeffValid(number: String): Boolean =
        number.reversed().withIndex().fold(0) { check, (position, digit) ->
            MULTIPLY[check][PERMUTE[position % PERMUTE.size][digit.digitToInt()]]
        } == 0

    private const val BASE = 10
    private const val PARTITION_END = 3

    /** `00` for a concept in the international release, `10` for one in an extension, such as India's. */
    private val CONCEPT_PARTITIONS = setOf("00", "10")

    private val MULTIPLY =
        arrayOf(
            intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9),
            intArrayOf(1, 2, 3, 4, 0, 6, 7, 8, 9, 5),
            intArrayOf(2, 3, 4, 0, 1, 7, 8, 9, 5, 6),
            intArrayOf(3, 4, 0, 1, 2, 8, 9, 5, 6, 7),
            intArrayOf(4, 0, 1, 2, 3, 9, 5, 6, 7, 8),
            intArrayOf(5, 9, 8, 7, 6, 0, 4, 3, 2, 1),
            intArrayOf(6, 5, 9, 8, 7, 1, 0, 4, 3, 2),
            intArrayOf(7, 6, 5, 9, 8, 2, 1, 0, 4, 3),
            intArrayOf(8, 7, 6, 5, 9, 3, 2, 1, 0, 4),
            intArrayOf(9, 8, 7, 6, 5, 4, 3, 2, 1, 0),
        )

    private val PERMUTE =
        arrayOf(
            intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9),
            intArrayOf(1, 5, 7, 6, 2, 8, 3, 0, 9, 4),
            intArrayOf(5, 8, 0, 3, 7, 9, 6, 1, 4, 2),
            intArrayOf(8, 9, 1, 6, 0, 4, 3, 5, 2, 7),
            intArrayOf(9, 4, 5, 3, 1, 2, 6, 8, 7, 0),
            intArrayOf(4, 2, 8, 6, 5, 7, 3, 9, 0, 1),
            intArrayOf(2, 7, 9, 3, 8, 0, 6, 4, 1, 5),
            intArrayOf(7, 0, 4, 6, 9, 1, 3, 2, 5, 8),
        )
}
