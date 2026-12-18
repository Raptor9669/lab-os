package com.labos.identity.internal.domain

import com.labos.identity.PractitionerId
import com.labos.platform.FieldError
import java.time.Instant

/** The kind of register a practitioner is on (ADR-057). */
internal enum class RegisterKind(
    val code: String,
) {
    MEDICAL("medical"),
    DENTAL("dental"),
    AYUSH("ayush"),
    HOMOEOPATHY("homoeopathy"),
    ;

    companion object {
        fun fromCode(code: String): RegisterKind = entries.first { it.code == code }
    }
}

/** A practitioner's name as on the slip, without a title, with the forms name search uses. */
internal data class PractitionerName(
    val asEntered: String,
    val script: String,
    val latin: String,
    val key: String,
) {
    val tokens: Set<String> get() = NameNormaliser.normalise(asEntered).tokens

    companion object {
        const val MAX_LENGTH = 100

        /** A title before the name, which the index leaves out: Dr, Dr., Doctor, डॉ, डॉ., डॉक्टर. */
        private val TITLE = Regex("""^(?:dr\.?|doctor|डॉ\.?|डॉक्टर)\s+""", RegexOption.IGNORE_CASE)
        private val ALLOWED = Regex("""^\p{L}[\p{L}\p{M}‌‍ .'’-]*$""")
        private val SPACES = Regex("""\s+""")

        /** [text] with single spaces and without a title before it. */
        fun withoutTitle(text: String): String = text.trim().replace(SPACES, " ").replaceFirst(TITLE, "")

        /** [entered] as a practitioner's name; null unless it has letters, and only letters, spaces and . ' -. */
        fun of(entered: String): PractitionerName? {
            val name = withoutTitle(entered)
            if (name.isEmpty() || name.length > MAX_LENGTH || !ALLOWED.matches(name)) return null
            val normalised = NameNormaliser.normalise(name)
            if (normalised.key.isEmpty()) return null
            return PractitionerName(name, normalised.script, normalised.latin, normalised.key)
        }
    }
}

/** A practitioner in the lab's index, known by where they are registered and their number there. */
internal data class Practitioner(
    val id: PractitionerId,
    val name: PractitionerName,
    val qualification: String?,
    val registerKind: RegisterKind,
    /** ISO 3166-2:IN, or [PractitionerTerms.NATIONAL] for a national commission's register. */
    val registerState: String,
    val registrationNumber: String,
    val hprId: String?,
    val createdAt: Instant,
    /** For the doctor's copy of reports (ADR-080); null until the desk gives it. */
    val mobile: String? = null,
) {
    override fun toString(): String = "Practitioner($id)"
}

/** What the desk enters to add a practitioner. */
internal data class PractitionerForm(
    val fullName: String,
    val qualification: String?,
    val registerKind: RegisterKind,
    val registerState: String,
    val registrationNumber: String,
    val hprId: String?,
    val mobile: String? = null,
)

/** A practitioner's details, checked. */
internal data class PractitionerDetails(
    val name: PractitionerName,
    val qualification: String?,
    val registerKind: RegisterKind,
    val registerState: String,
    val registrationNumber: String,
    val hprId: String?,
    val mobile: String?,
)

/** How a practitioner's details are checked (ADR-057). */
internal object PractitionerTerms {
    const val NATIONAL = "IN"
    const val MAX_QUALIFICATION = 60
    const val HPR_DIGITS = 14

    /**
     * The states and union territories of India, as ISO 3166-2:IN codes them since its 2023
     * update (IN-CG, IN-OD, IN-TS and IN-UK replacing IN-CT, IN-OR, IN-TG and IN-UT).
     */
    val STATES: Set<String> =
        setOf(
            "AN",
            "AP",
            "AR",
            "AS",
            "BR",
            "CG",
            "CH",
            "DH",
            "DL",
            "GA",
            "GJ",
            "HP",
            "HR",
            "JH",
            "JK",
            "KA",
            "KL",
            "LA",
            "LD",
            "MH",
            "ML",
            "MN",
            "MP",
            "MZ",
            "NL",
            "OD",
            "PB",
            "PY",
            "RJ",
            "SK",
            "TN",
            "TR",
            "TS",
            "UK",
            "UP",
            "WB",
        ).mapTo(LinkedHashSet()) { "IN-$it" }

    private val REGISTRATION = Regex("^[A-Z0-9][A-Z0-9/.-]{0,29}$")
    private val SPACES = Regex("""\s+""")
    private val SEPARATORS = Regex("[\\s-]+")
    private val HPR = Regex("^[0-9]{$HPR_DIGITS}$")
    private val MOBILE = Regex("^[6-9][0-9]{9}$")

    /** [form]'s details, or every reason they can't be, each at the field it concerns. */
    fun check(form: PractitionerForm): Pair<PractitionerDetails?, List<FieldError>> {
        val errors = mutableListOf<FieldError>()
        val name = PractitionerName.of(form.fullName)
        if (name == null) errors += FieldError("fullName", if (form.fullName.isBlank()) "Required" else "Format")
        val qualification = form.qualification?.trim()?.replace(SPACES, " ")?.takeIf { it.isNotEmpty() }
        if (qualification != null && qualification.length > MAX_QUALIFICATION) errors += FieldError("qualification", "Size")
        if (form.registerState != NATIONAL && form.registerState !in STATES) errors += FieldError("registerState", "Unknown")
        val number = form.registrationNumber.replace(SPACES, "").uppercase()
        when {
            number.isEmpty() -> errors += FieldError("registrationNumber", "Required")
            !REGISTRATION.matches(number) -> errors += FieldError("registrationNumber", "Format")
        }
        val hpr = form.hprId?.replace(SEPARATORS, "")?.takeIf { it.isNotEmpty() }
        if (hpr != null && !HPR.matches(hpr)) errors += FieldError("hprId", "Format")
        val mobile = mobile(form.mobile)
        if (form.mobile != null && mobile == null) errors += FieldError("mobile", "Format")
        if (errors.isNotEmpty()) return null to errors
        val details = PractitionerDetails(checkNotNull(name), qualification, form.registerKind, form.registerState, number, hpr, mobile)
        return details to emptyList()
    }

    /** [entered] as a mobile number, ten digits starting 6 to 9 once spaces and hyphens are dropped; null if it isn't one. */
    fun mobile(entered: String?): String? = entered?.replace(SEPARATORS, "")?.takeIf(MOBILE::matches)

    /**
     * What a practitioner search looks for: a registration number's start when [query] has a digit,
     * else the words of a name; null when it has neither a letter nor a digit.
     */
    fun query(query: String): PractitionerQuery? {
        val text = query.trim()
        if (text.isEmpty() || text.length > PractitionerName.MAX_LENGTH) return null
        if (text.any(Char::isDigit)) {
            val number = text.replace(SPACES, "").uppercase()
            return if (REGISTRATION.matches(number)) PractitionerQuery.ByRegistration(number) else null
        }
        val name = NameNormaliser.normalise(PractitionerName.withoutTitle(text))
        val words = name.wordForms.filter { it.isNotEmpty() }.take(PatientQuery.MAX_WORDS)
        return if (words.isEmpty()) null else PractitionerQuery.ByName(name.key, words)
    }
}

/** What a practitioner search looks for. */
internal sealed interface PractitionerQuery {
    data class ByRegistration(
        val prefix: String,
    ) : PractitionerQuery

    data class ByName(
        val key: String,
        val wordPrefixes: List<Set<String>>,
    ) : PractitionerQuery
}
