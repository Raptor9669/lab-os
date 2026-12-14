package com.labos.integration.internal.domain

/**
 * A text message's template: the values it takes, and its text in each language, which each lab
 * registers as its own DLT and WhatsApp template (implementation guide §12.2, §12.3).
 */
internal data class MessageTemplate(
    val key: String,
    val parameters: Set<String>,
    /** The text in each language, by language code; English is always there. */
    val texts: Map<String, String>,
    /** The parameters that hold a link to a patient page, which may be longer than a variable (ADR-031). */
    val links: Set<String> = emptySet(),
) {
    init {
        require(KEY_FORMAT.matches(key)) { "Message template key $key must be a module, a dot, then a name" }
        require(DEFAULT_LANGUAGE in texts) { "Message template $key has no English text" }
        require(parameters.containsAll(links)) {
            "Message template $key names links that aren't parameters: ${(links - parameters).sorted()}"
        }
        val problems = texts.flatMap { (language, text) -> problemsIn(text, parameters).map { "$language: $it" } }
        require(problems.isEmpty()) { "Message template $key is invalid: ${problems.joinToString("; ")}" }
    }

    /** The language a message for someone who reads [language] goes out in. */
    fun languageFor(language: String): String = if (language in texts) language else DEFAULT_LANGUAGE

    /**
     * Refuses [values] unless they are exactly this template's parameters, each fit for a template
     * variable, or, for a link, a web address that fits the variables a link is registered as.
     */
    fun check(values: Map<String, String>) {
        require(values.keys == parameters) {
            "Message template $key takes ${parameters.sorted()}, not ${values.keys.sorted()}"
        }
        values.forEach { (name, value) ->
            if (name in links) {
                require(LINK_FORMAT.matches(value) && value.length <= MAX_LINK_LENGTH) {
                    "Link $name of message template $key must be a web address of at most $MAX_LINK_LENGTH characters"
                }
            } else {
                require(value.isNotBlank() && value.length <= MAX_VALUE_LENGTH && value.none { it.isISOControl() }) {
                    "Value $name of message template $key must be one line of 1 to $MAX_VALUE_LENGTH characters"
                }
            }
        }
    }

    /** The text in [language] (or English), with [values] in place of its placeholders. */
    fun render(
        language: String,
        values: Map<String, String>,
    ): String {
        check(values)
        // One pass, so a value that looks like a placeholder is never filled in itself.
        return PLACEHOLDER.replace(texts.getValue(languageFor(language))) { values.getValue(it.groupValues[1]) }
    }

    companion object {
        const val DEFAULT_LANGUAGE = "en"

        /** A DLT template variable holds at most 30 characters. */
        const val MAX_VALUE_LENGTH = 30

        /**
         * A link is registered on DLT as three adjacent variables, after the lab whitelists the
         * patient pages' domain as its call to action (guide §12.3, ADR-031).
         */
        const val MAX_LINK_LENGTH = 3 * MAX_VALUE_LENGTH
        val LINK_FORMAT = Regex("^https?://[A-Za-z0-9.:-]+(/[A-Za-z0-9._~/-]*)?$")
        val KEY_FORMAT = Regex("^[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+$")
        val PARAMETER_FORMAT = Regex("^[a-z][A-Za-z0-9]*$")
        val LANGUAGE_FORMAT = Regex("^[a-z]{2,3}$")
        private val PLACEHOLDER = Regex("\\{([A-Za-z0-9]+)}")

        /** What is wrong with [text] as a template that takes [parameters]: none when it is fine. */
        fun problemsIn(
            text: String,
            parameters: Set<String>,
        ): List<String> {
            val used = PLACEHOLDER.findAll(text).map { it.groupValues[1] }.toSet()
            return buildList {
                if (text.isBlank()) add("empty")
                (used - parameters).sorted().forEach { add("unknown placeholder {$it}") }
                (parameters - used).sorted().forEach { add("no placeholder for parameter $it") }
                if (PLACEHOLDER.replace(text, "").any { it == '{' || it == '}' }) add("a brace that is not part of a placeholder")
            }
        }
    }
}
