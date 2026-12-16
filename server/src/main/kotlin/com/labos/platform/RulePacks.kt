package com.labos.platform

/** A document a lab's establishment registration may have to be printed on. */
enum class RegistrationDocument(
    val code: String,
) {
    REPORT("report"),
    BILL("bill"),
    ;

    companion object {
        fun fromCode(code: String): RegistrationDocument? = entries.firstOrNull { it.code == code }
    }
}

/** The registration a state's law requires of a lab, and how its documents name it (plan §4.3). */
data class EstablishmentRegistration(
    /** The law the lab is registered under. */
    val law: String,
    /** What documents print before the number, such as `CE Registration No.`. */
    val label: String,
    /** The documents that must carry the number. */
    val showOn: Set<RegistrationDocument>,
)

/**
 * Which departments' reports a registered postgraduate signs, by the subject of their degree: only
 * within their own subject (plan §4.3, §11; ADR-047).
 */
data class SignatoryRules(
    val departmentsBySubject: Map<Subject, Set<Department>>,
) {
    init {
        require(departmentsBySubject.isNotEmpty() && departmentsBySubject.values.none { it.isEmpty() }) {
            "Signatory rules name at least one subject, each with at least one department"
        }
    }

    /** The departments someone holding [qualifications] signs for. */
    fun departmentsFor(qualifications: Collection<Qualification>): Set<Department> =
        qualifications.flatMapTo(HashSet()) { departmentsBySubject[it.subject].orEmpty() }
}

/**
 * The rules a site follows for its state (implementation guide §5.7, ADR-045), at one published
 * version, with what it takes from the packs it extends already applied. A version never changes,
 * so a document that names the version it followed can always be explained.
 */
data class RulePack(
    val id: String,
    val version: String,
    val name: String,
    /** The registration the state's law requires, or null where no such law is in force. */
    val establishmentRegistration: EstablishmentRegistration?,
    /** Who signs which reports, or null in a version published before packs said (ADR-047): then no one may. */
    val signatories: SignatoryRules? = null,
) {
    /** Whether [document] must print the site's registration number. */
    fun showsRegistrationOn(document: RegistrationDocument): Boolean = establishmentRegistration?.showOn?.contains(document) == true
}

/**
 * The rule-packs, for behaviour that varies by state (plan §4.8). Code asks for a site's pack, never
 * for a state by name (plan §12.2 rule 7). It checks no permission: the use case calling it has
 * checked its own.
 */
interface RulePacks {
    /** The pack [site] of the current lab follows now. */
    fun forSite(site: SiteId): RulePack

    /** The pack a site in [stateCode], an ISO 3166-2:IN code, follows now. */
    fun forState(stateCode: String): RulePack
}
