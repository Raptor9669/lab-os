package com.labos.platform

import java.time.LocalDate

/** A postgraduate medical degree a signatory may hold (plan §4.3, ADR-047). */
enum class Degree(
    val code: String,
) {
    /** Doctor of Medicine. */
    MD("md"),

    /** Diplomate of National Board. */
    DNB("dnb"),
    ;

    companion object {
        fun fromCode(code: String): Degree? = entries.firstOrNull { it.code == code }
    }
}

/** The subject of a postgraduate medical degree whose holders sign laboratory reports (plan §4.3). */
enum class Subject(
    val code: String,
) {
    PATHOLOGY("pathology"),
    MICROBIOLOGY("microbiology"),
    BIOCHEMISTRY("biochemistry"),
    ;

    companion object {
        fun fromCode(code: String): Subject? = entries.firstOrNull { it.code == code }
    }
}

/** A qualification as the registry records it, such as MD in Pathology. */
data class Qualification(
    val degree: Degree,
    val subject: Subject,
)

/** A registration with a medical council, such as a state medical council, as the lab admin recorded it. */
data class CouncilRegistration(
    /** The council's name, as the registration certificate gives it. */
    val council: String,
    val number: String,
    /** The last day it is valid; null for a registration without a renewal date. */
    val validUntil: LocalDate?,
) {
    /** Whether it is valid on [date]. */
    fun validOn(date: LocalDate): Boolean = validUntil == null || !date.isAfter(validUntil)
}

/**
 * What the lab has recorded of a staff member's professional standing (implementation guide §22.3,
 * ADR-047): the name their council registers them under, which reports print, their qualifications
 * and their council registration.
 */
data class StaffProfile(
    val userId: UserId,
    val registeredName: String,
    val qualifications: Set<Qualification>,
    val councilRegistration: CouncilRegistration?,
)

/**
 * The staff registry, for the modules that check a staff member's standing, such as the signatory
 * engine. It checks no permission of its own: the use case calling it has checked its own.
 */
interface StaffRegistry {
    /** [user]'s profile in the current lab, or null when the lab has recorded none. */
    fun profile(user: UserId): StaffProfile?

    /**
     * The profiles of the active staff who hold [permission] at [site], by a grant for it or for
     * every site, in the order of their registered names: those the lab has recorded no profile for
     * are left out.
     */
    fun holding(
        permission: String,
        site: SiteId,
    ): List<StaffProfile>
}
