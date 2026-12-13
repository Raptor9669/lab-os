package com.labos.testkit.synthetic

import java.time.LocalDate
import java.time.Period
import kotlin.random.Random
import kotlin.random.nextInt

/**
 * Seeded synthetic Indian people for tests and the demo tenant (implementation guide §13.4). No
 * real patient data is ever used outside production.
 *
 * The same seed and reference date always give the same people, and a longer sample starts with
 * the shorter one, so a failure reproduces from its seed. Households share one mobile number and
 * pincode; about one person in twenty has a single name; a quarter are registered in Devanagari;
 * and some adults know only their age. The first household is always the [Canaries] household,
 * so every sample carries the values the log-leak check looks for.
 *
 * Mobile numbers have the right shape but may belong to real people: nothing may ever send to
 * them. Email addresses use the reserved example.com domain.
 */
class SyntheticPeople(
    private val seed: Long = DEFAULT_SEED,
    private val asOf: LocalDate = DEFAULT_AS_OF,
) {
    /** An endless, repeatable sequence of households: take as many as the test needs. */
    fun households(): Sequence<SyntheticHousehold> =
        sequence {
            yield(Canaries.household(asOf))
            val random = Random(seed)
            val usedMobiles = mutableSetOf(Canaries.MOBILE)
            generateSequence(Canaries.HOUSEHOLD + 1) { it + 1 }.forEach { number ->
                yield(household(number, random, usedMobiles))
            }
        }

    /** Everyone in [households], household by household. */
    fun people(): Sequence<SyntheticPerson> = households().flatMap { it.members }

    private fun household(
        number: Int,
        random: Random,
        usedMobiles: MutableSet<String>,
    ): SyntheticHousehold {
        val shared =
            Shared(
                number = number,
                family = IndianNames.family.random(random),
                mobile = uniqueMobile(random, usedMobiles),
                pincode = NcrPincodes.all.random(random),
            )
        val size = HOUSEHOLD_SIZES.pick(random)
        val head = person(shared, sexOf(random), random.nextInt(HEAD_AGES), random, mayHaveEmail = true)
        val members =
            buildList {
                add(head)
                if (size > 1) add(person(shared, partnerOf(head.sex, random), random.nextInt(ADULT_AGES), random))
                repeat(size - 2) { add(person(shared, sexOf(random), random.nextInt(ANY_AGE), random)) }
            }
        return SyntheticHousehold(number, members)
    }

    private fun person(
        shared: Shared,
        sex: Sex,
        age: Int,
        random: Random,
        mayHaveEmail: Boolean = false,
    ): SyntheticPerson {
        val given = givenNamesFor(sex, random).random(random)
        val family = shared.family.takeUnless { random.percent(SINGLE_NAME_PERCENT) }
        val dateOfBirth = asOf.minusYears(age.toLong()).minusDays(random.nextLong(DAYS_IN_YEAR))
        val ageOnly = age >= ADULT_AGE && random.percent(AGE_ONLY_PERCENT)
        return SyntheticPerson(
            latinName = PersonName(given.latin, family?.latin),
            devanagariName = PersonName(given.devanagari, family?.devanagari),
            registeredIn = if (random.percent(DEVANAGARI_PERCENT)) Script.DEVANAGARI else Script.LATIN,
            sex = sex,
            dateOfBirth = dateOfBirth.takeUnless { ageOnly },
            ageYears = Period.between(dateOfBirth, asOf).years,
            mobile = shared.mobile,
            email = emailOf(given, family, shared.number).takeIf { mayHaveEmail && random.percent(EMAIL_PERCENT) },
            pincode = shared.pincode,
            household = shared.number,
        )
    }

    private fun givenNamesFor(
        sex: Sex,
        random: Random,
    ): List<ScriptedName> =
        when (sex) {
            Sex.FEMALE -> IndianNames.female
            Sex.MALE -> IndianNames.male
            Sex.OTHER -> if (random.nextBoolean()) IndianNames.female else IndianNames.male
        }

    private fun sexOf(random: Random): Sex =
        when {
            random.percent(OTHER_SEX_PERCENT) -> Sex.OTHER
            random.nextBoolean() -> Sex.FEMALE
            else -> Sex.MALE
        }

    private fun partnerOf(
        sex: Sex,
        random: Random,
    ): Sex =
        when (sex) {
            Sex.FEMALE -> Sex.MALE
            Sex.MALE -> Sex.FEMALE
            Sex.OTHER -> sexOf(random)
        }

    /** Ten digits starting 6 to 9, as Indian mobile numbers do, never one already used. */
    private fun uniqueMobile(
        random: Random,
        used: MutableSet<String>,
    ): String = generateSequence { mobileNumber(random) }.first { used.add(it) }

    private fun mobileNumber(random: Random): String =
        random.nextInt(MOBILE_FIRST_DIGITS).toString() + random.nextLong(MOBILE_REST).toString().padStart(MOBILE_REST_DIGITS, '0')

    private fun emailOf(
        given: ScriptedName,
        family: ScriptedName?,
        household: Int,
    ): String = (listOfNotNull(given.latin, family?.latin).joinToString(".") + household + "@example.com").lowercase()

    private data class Shared(
        val number: Int,
        val family: ScriptedName,
        val mobile: String,
        val pincode: String,
    )

    companion object {
        const val DEFAULT_SEED = 20_261_214L
        val DEFAULT_AS_OF: LocalDate = LocalDate.of(2026, 1, 1)

        private const val ADULT_AGE = 18
        private val HEAD_AGES = 22..80
        private val ADULT_AGES = 20..80
        private val ANY_AGE = 0..90
        private const val DAYS_IN_YEAR = 365L
        private const val SINGLE_NAME_PERCENT = 5
        private const val AGE_ONLY_PERCENT = 20
        private const val DEVANAGARI_PERCENT = 25
        private const val EMAIL_PERCENT = 30
        private const val OTHER_SEX_PERCENT = 1
        private val MOBILE_FIRST_DIGITS = 6..9
        private const val MOBILE_REST_DIGITS = 9
        private const val MOBILE_REST = 1_000_000_000L

        /** Household sizes and how often each occurs, in percent. */
        private val HOUSEHOLD_SIZES = listOf(1 to 35, 2 to 25, 3 to 20, 4 to 15, 5 to 5)

        private fun Random.percent(percent: Int): Boolean = nextInt(100) < percent

        /** One value, chosen with the probability its weight gives it. */
        private fun List<Pair<Int, Int>>.pick(random: Random): Int {
            var roll = random.nextInt(sumOf { it.second })
            for ((value, weight) in this) {
                if (roll < weight) return value
                roll -= weight
            }
            error("The roll is always below the total weight")
        }
    }
}
