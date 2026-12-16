package com.labos.platform

/**
 * A laboratory department, which each of the lab's tests belongs to (ADR-047). Rule-packs say which
 * departments a signatory of each subject signs for ([SignatoryRules]), so the list is shared by the
 * catalogue and the packs. It grows only as the pathologist confirms where a new one's reports are
 * signed: serology, immunology and molecular testing wait for that.
 */
enum class Department(
    val code: String,
) {
    HAEMATOLOGY("haematology"),
    CLINICAL_PATHOLOGY("clinical_pathology"),
    BIOCHEMISTRY("biochemistry"),
    MICROBIOLOGY("microbiology"),
    HISTOPATHOLOGY("histopathology"),
    CYTOPATHOLOGY("cytopathology"),
    ;

    companion object {
        fun fromCode(code: String): Department? = entries.firstOrNull { it.code == code }
    }
}
