package com.labos.catalog.internal.domain

import java.security.MessageDigest
import java.time.LocalDate
import java.util.HexFormat

/**
 * A test in the India base catalogue (implementation guide §22.9): mapped once to LOINC, UCUM and
 * SNOMED CT, with the source of the mapping and the pathologist who approved it. Once published, it
 * never changes ([contentHash]).
 */
internal data class BaseTest(
    val code: String,
    val release: String,
    val name: String,
    val loinc: String,
    /** The UCUM unit; null for a test with no unit, such as a blood group. */
    val unit: String?,
    val specimenCode: String,
    val specimenName: String,
    val methods: List<String>,
    val synonyms: List<String>,
    val source: String,
    val approvedBy: String,
    val approvedOn: LocalDate,
) {
    /** Each rule this base test breaks, by the column that breaks it. Empty when it is valid. */
    fun problems(): List<Pair<String, String>> =
        buildList {
            if (!CODE.matches(code)) add("code" to "Format")
            if (!RELEASE.matches(release)) add("release" to "Format")
            if (name.isBlank() || name.length > MAX_TEXT) add("name" to "Size")
            if (!Codes.isLoinc(loinc)) add("loinc" to "CheckDigit")
            if (unit != null && !UNIT.matches(unit)) add("ucum_unit" to "Format")
            if (!Codes.isSnomedConcept(specimenCode)) add("specimen_snomed" to "CheckDigit")
            if (specimenName.isBlank()) add("specimen_name" to "NotBlank")
            if (source.isBlank()) add("source" to "NotBlank")
            if (approvedBy.isBlank()) add("approved_by" to "NotBlank")
        }

    /** A SHA-256 of everything published about the test, to notice a published test being changed. */
    fun contentHash(): String {
        val canonical =
            listOf(code, release, name, loinc, unit.orEmpty(), specimenCode, specimenName)
                .plus(methods.joinToString(LIST_SEPARATOR))
                .plus(synonyms.joinToString(LIST_SEPARATOR))
                .plus(listOf(source, approvedBy, approvedOn.toString()))
                .joinToString(FIELD_SEPARATOR)
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray()))
    }

    private companion object {
        val CODE = Regex("^[A-Z][A-Z0-9-]{0,31}$")
        val RELEASE = Regex("""^\d{4}\.\d{2}\.\d+$""")

        /** UCUM's printable characters, without spaces (UCUM §2). The full grammar is the source's to get right. */
        val UNIT = Regex("""^[!-~]{1,40}$""")
        const val MAX_TEXT = 200
        const val FIELD_SEPARATOR = "\u001F"
        const val LIST_SEPARATOR = "\u001E"
    }
}
