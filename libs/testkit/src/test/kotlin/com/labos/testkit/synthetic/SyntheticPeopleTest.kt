package com.labos.testkit.synthetic

import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.collections.shouldNotContainAnyOf
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldMatch
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.Period

class SyntheticPeopleTest {
    private val sample = SyntheticPeople().people().take(SAMPLE_SIZE).toList()

    @Test
    fun `the same seed gives the same people, and a longer sample starts with a shorter one`() {
        SyntheticPeople().people().take(SAMPLE_SIZE).toList() shouldBe sample
        SyntheticPeople().people().take(SAMPLE_SIZE / 10).toList() shouldBe sample.take(SAMPLE_SIZE / 10)
        SyntheticPeople(seed = 7).people().take(SAMPLE_SIZE).toList() shouldNotBe sample
    }

    @Test
    fun `every sample starts with the canary household, and no one else carries a canary value`() {
        val (canaries, everyoneElse) = sample.partition { it.household == 0 }

        canaries.map { it.latinName.given } shouldBe listOf("Ojasvini", "Tejomay")
        everyoneElse.forEach { person ->
            listOf(person.latinName.full, person.devanagariName.full, person.mobile, person.email.orEmpty())
                .flatMap { Canaries.findIn(it) }
                .shouldNotContainAnyOf(Canaries.values)
        }
    }

    @Test
    fun `households share a mobile number and pincode, and no two households share a number`() {
        val households = sample.groupBy { it.household }

        households.values.forEach { members ->
            members.map { it.mobile }.distinct().size shouldBe 1
            members.map { it.pincode }.distinct().size shouldBe 1
        }
        households.values.map { it.first().mobile }.distinct().size shouldBe households.size
        households.values.count { it.size > 1 } shouldBeGreaterThan households.size / 2
    }

    @Test
    fun `the people look like the patients of a lab in the NCR`() {
        sample.forEach { person ->
            person.mobile shouldMatch Regex("^[6-9][0-9]{9}$")
            person.pincode shouldBeIn NcrPincodes.all
            person.ageYears shouldBeInRange 0..90
            person.email?.shouldEndWith("@example.com")
            person.dateOfBirth?.let { Period.between(it, SyntheticPeople.DEFAULT_AS_OF).years shouldBe person.ageYears }
        }
        sample.count { it.latinName.family == null } shouldBeGreaterThan 0
        sample.count { it.dateOfBirth == null } shouldBeGreaterThan SAMPLE_SIZE / 20
        sample.count { it.registeredIn == Script.DEVANAGARI } shouldBeGreaterThan SAMPLE_SIZE / 10
        sample.count { it.ageYears < 18 } shouldBeGreaterThan 0
        sample.map { it.sex }.toSet() shouldBe Sex.entries.toSet()
    }

    @Test
    fun `only adults are recorded by age alone`() {
        sample.filter { it.dateOfBirth == null }.forEach { it.ageYears shouldBeInRange 18..90 }
    }

    @Test
    fun `the registered name is in the registered script`() {
        sample.forEach { person ->
            val devanagari = person.name.full.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.DEVANAGARI }
            devanagari shouldBe (person.registeredIn == Script.DEVANAGARI)
        }
    }

    @Test
    fun `the reference date moves birth dates, not ages`() {
        val later = SyntheticPeople(asOf = LocalDate.of(2030, 6, 1)).people().take(SAMPLE_SIZE).toList()

        later.map { it.ageYears } shouldBe sample.map { it.ageYears }
    }

    private companion object {
        const val SAMPLE_SIZE = 1_000
    }
}
