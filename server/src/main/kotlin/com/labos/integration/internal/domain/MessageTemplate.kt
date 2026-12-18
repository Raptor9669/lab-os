package com.labos.integration.internal.domain

/**
 * A message's template: the values it takes, and its text in each language, which each lab
 * registers as its own DLT and WhatsApp template (implementation guide §12.2, §12.3). A template
 * with a subject in each of its languages may go by email too, the text as its body, from the lab's
 * name, which is its labName value (guide §12.4).
 */
internal data class MessageTemplate(
    val key: String,
    val parameters: Set<String>,
    /** The text in each language, by language code; English is always there. */
    val texts: Map<String, String>,
    /** The parameters that hold a link to a patient page, which may be longer than a variable (ADR-031). */
    val links: Set<String> = emptySet(),
    /** An email's subject in each language, by language code: none for a template that never goes by email. */
    val subjects: Map<String, String> = emptyMap(),
) {
    /** Whether a message from this template may go by email. */
    val byEmail: Boolean get() = subjects.isNotEmpty()

    init {
        require(KEY_FORMAT.matches(key)) { "Message template key $key must be a module, a dot, then a name" }
        require(DEFAULT_LANGUAGE in texts) { "Message template $key has no English text" }
        require(parameters.containsAll(links)) {
            "Message template $key names links that aren't parameters: ${(links - parameters).sorted()}"
        }
        val problems = texts.flatMap { (language, text) -> problemsIn(text, parameters).map { "$language: $it" } }
        require(problems.isEmpty()) { "Message template $key is invalid: ${problems.joinToString("; ")}" }
        val subjectProblems = subjectProblemsIn(subjects, parameters, texts.keys)
        require(subjectProblems.isEmpty()) { "Message template $key is invalid: ${subjectProblems.joinToString("; ")}" }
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

    /** The email subject in [language] (or English), with [values] in place of its placeholders. */
    fun subject(
        language: String,
        values: Map<String, String>,
    ): String {
        check(byEmail) { "Message template $key has no email subject" }
        check(values)
        val subject = subjects[language] ?: subjects.getValue(DEFAULT_LANGUAGE)
        return PLACEHOLDER.replace(subject) { values.getValue(it.groupValues[1]) }
    }

    companion object {
        const val DEFAULT_LANGUAGE = "en"

        /** The parameter an email's sender name comes from: the lab's name (guide §12.4). */
        const val SENDER_NAME = "labName"

        /** An email subject is one short line, which mail apps show whole. */
        const val MAX_SUBJECT_LENGTH = 120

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

        /**
         * What is wrong with [subjects] as the email subjects of a template that takes [parameters]
         * and has texts in [languages]: none when it is fine, or when it never goes by email. A
         * subject needs not use every parameter, and its template needs the lab's name to send from.
         */
        fun subjectProblemsIn(
            subjects: Map<String, String>,
            parameters: Set<String>,
            languages: Set<String>,
        ): List<String> =
            buildList {
                if (subjects.isEmpty()) return@buildList
                if (SENDER_NAME !in parameters) add("an email needs the parameter $SENDER_NAME to send from")
                (languages - subjects.keys).sorted().forEach { add("subject.$it is missing") }
                (subjects.keys - languages).sorted().forEach { add("subject.$it has no text") }
                subjects.forEach { (language, subject) ->
                    if (subject.isBlank() || subject.length > MAX_SUBJECT_LENGTH || subject.any { it.isISOControl() }) {
                        add("subject.$language must be one line of 1 to $MAX_SUBJECT_LENGTH characters")
                    }
                    val used = PLACEHOLDER.findAll(subject).map { it.groupValues[1] }.toSet()
                    (used - parameters).sorted().forEach { add("subject.$language: unknown placeholder {$it}") }
                }
            }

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
