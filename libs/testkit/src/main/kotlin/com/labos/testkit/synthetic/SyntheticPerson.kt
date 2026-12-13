package com.labos.testkit.synthetic

import java.time.LocalDate

/** The scripts a lab registers names in. */
enum class Script { LATIN, DEVANAGARI }

enum class Sex { FEMALE, MALE, OTHER }

/** A name as a person gives it: a given name and, for most people, a family name. */
data class PersonName(
    val given: String,
    val family: String?,
) {
    val full: String get() = listOfNotNull(given, family).joinToString(" ")
}

/**
 * One synthetic person. Every person has their name in both scripts, so a test can register the
 * same person once in each and expect a match; [registeredIn] says which one this registration uses.
 */
data class SyntheticPerson(
    val latinName: PersonName,
    val devanagariName: PersonName,
    val registeredIn: Script,
    val sex: Sex,
    /** Null when the person knows only their age, as many older patients do. */
    val dateOfBirth: LocalDate?,
    /** Whole years on the generator's reference date. */
    val ageYears: Int,
    /** Ten digits, shared by everyone in the household. */
    val mobile: String,
    val email: String?,
    val pincode: String,
    val household: Int,
) {
    /** The name as registered, in [registeredIn]'s script. */
    val name: PersonName
        get() =
            when (registeredIn) {
                Script.LATIN -> latinName
                Script.DEVANAGARI -> devanagariName
            }
}

/** People who live together and share one mobile number and pincode, as Indian families often do. */
data class SyntheticHousehold(
    val number: Int,
    val members: List<SyntheticPerson>,
) {
    init {
        require(members.isNotEmpty()) { "A household has at least one member" }
    }

    val mobile: String get() = members.first().mobile
}
