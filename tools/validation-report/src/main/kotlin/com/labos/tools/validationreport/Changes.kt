package com.labos.tools.validationreport

/**
 * What a release changes in the requirement registry, against the previous release's (guide §13.5).
 * With no previous registry, the release is the first, and every requirement is new.
 */
data class Changes(
    val added: List<Requirement>,
    /** Requirements whose title, statement, source, risk or verification changed. */
    val changed: List<Requirement>,
    val withdrawn: List<Requirement>,
    val first: Boolean,
) {
    companion object {
        fun between(
            previous: List<Requirement>?,
            current: List<Requirement>,
        ): Changes {
            if (previous == null) return Changes(current, emptyList(), emptyList(), first = true)
            val before = previous.associateBy { it.id }
            val now = current.associateBy { it.id }
            return Changes(
                added = current.filter { it.id !in before },
                changed = current.filter { requirement -> before[requirement.id]?.let { it != requirement } == true },
                withdrawn = previous.filter { it.id !in now },
                first = false,
            )
        }
    }
}
