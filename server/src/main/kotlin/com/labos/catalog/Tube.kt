package com.labos.catalog

/** What a test's specimen is collected in (ADR-037), by which samples are grouped into tubes (ADR-041). */
enum class Tube(
    val code: String,
) {
    EDTA("edta"),
    SERUM("serum"),
    FLUORIDE("fluoride"),
    CITRATE("citrate"),
    HEPARIN("heparin"),
    URINE("urine"),
    STOOL("stool"),
    OTHER("other"),
    ;

    companion object {
        fun fromCode(code: String): Tube? = entries.firstOrNull { it.code == code }
    }
}
