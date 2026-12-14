package com.labos.identity

/** A patient's sex as registered: the reference ranges and the report use it (implementation guide §22.7). */
enum class Sex(
    val code: String,
) {
    FEMALE("female"),
    MALE("male"),
    OTHER("other"),
    ;

    companion object {
        fun fromCode(code: String): Sex = entries.first { it.code == code }
    }
}
