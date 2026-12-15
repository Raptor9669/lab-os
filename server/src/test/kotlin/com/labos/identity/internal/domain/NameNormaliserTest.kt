package com.labos.identity.internal.domain

import com.labos.testkit.Verifies
import com.labos.testkit.synthetic.SyntheticPeople
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

@Verifies("REQ-IDEN-002")
class NameNormaliserTest {
    @ParameterizedTest(name = "{0} and {1}")
    @CsvSource(
        "Rahul Sharma, राहुल शर्मा",
        "Sapna, सपना",
        "Aarti, आरती",
        "Imran, इमरान",
        "Simran Singh, सिमरन सिंह",
        "Geeta, गीता",
        "Sanjay, संजय",
        "Lakshmi, लक्ष्मी",
        "Qureshi, कुरैशी",
        "Pandey, पांडे",
        "Bhatia, भाटिया",
        "Anjali, अंजलि",
        "Vikram Thakur, विक्रम ठाकुर",
    )
    fun `a name typed in Latin letters and in Devanagari has one key`(
        latin: String,
        devanagari: String,
    ) {
        NameNormaliser.normalise(latin).key shouldBe NameNormaliser.normalise(devanagari).key
    }

    @ParameterizedTest(name = "{0} and {1}")
    @CsvSource(
        "Deepak, Dipak",
        "Pooja, Puja",
        "Gaurav, Gourav",
        "Siddharth, Sidharth",
        "Mohammad, Mohamad",
        "Vishwas, Vishvas",
        "Laxmi, Lakshmi",
        "Fatima, Phatima",
    )
    fun `the usual spelling variants have one key`(
        one: String,
        other: String,
    ) {
        NameNormaliser.normalise(one).key shouldBe NameNormaliser.normalise(other).key
    }

    @Test
    fun `the Latin form is said the way Hindi says it, without the vowels Hindi drops`() {
        NameNormaliser.normalise("राहुल शर्मा").latin shouldBe "rahul sarma"
        NameNormaliser.normalise("कमल").latin shouldBe "kamal"
        NameNormaliser.normalise("कमला").latin shouldBe "kamla"
        NameNormaliser.normalise("सपना").latin shouldBe "sapna"
        // A vowel before a consonant cluster stays, as does one before an anusvara.
        NameNormaliser.normalise("ओजस्विनी").latin shouldBe "ojasvini"
        NameNormaliser.normalise("अंजलि").latin shouldBe "anjali"
    }

    @Test
    @Verifies("REQ-SPEC-005")
    fun `a label prints a name in capital Latin letters, as typed or as said`() {
        NameNormaliser.inCapitalLatin("Rahul  Sharma ") shouldBe "RAHUL SHARMA"
        NameNormaliser.inCapitalLatin("Chaudhary") shouldBe "CHAUDHARY"
        NameNormaliser.inCapitalLatin("Mary D'Souza-Rao") shouldBe "MARY D'SOUZA-RAO"
        NameNormaliser.inCapitalLatin("Zoë Müller") shouldBe "ZOE MULLER"
        NameNormaliser.inCapitalLatin("राहुल शर्मा") shouldBe "RAHUL SARMA"
        NameNormaliser.inCapitalLatin("कमला Devi") shouldBe "KAMLA DEVI"
        NameNormaliser.inCapitalLatin("A^B \"C\"") shouldBe "AB C"
    }

    @Test
    fun `each word keeps every way it may be read, so search finds it however it is typed`() {
        NameNormaliser.normalise("गुरप्रीत").wordForms.single() shouldContain "gurprit"
        NameNormaliser.normalise("सपना").wordForms.single() shouldContain "sapan"
        NameNormaliser.normalise("Kamala").wordForms.single() shouldContain "kaml"
    }

    @Test
    fun `different names keep different keys`() {
        NameNormaliser.normalise("Aditya").key shouldNotBe NameNormaliser.normalise("Aditi").key
        NameNormaliser.normalise("Kamal").key shouldNotBe NameNormaliser.normalise("Kamla").key
        NameNormaliser.normalise("आदित्य").wordForms.single().contains("aditi") shouldBe false
    }

    @Test
    fun `punctuation separates words and apostrophes join them`() {
        NameNormaliser.normalise("R. K. D'Souza-Rao").latin shouldBe "r k dsouza rao"
    }

    @Test
    fun `the script is the one most of the letters are in`() {
        NameNormaliser.scriptOf("Rahul Sharma") shouldBe "Latn"
        NameNormaliser.scriptOf("राहुल शर्मा") shouldBe "Deva"
        NameNormaliser.scriptOf("ਹਰਪ੍ਰੀਤ") shouldBe "Guru"
        NameNormaliser.scriptOf("R. शर्मा") shouldBe "Deva"
    }

    @Test
    fun `most synthetic people's names fold to one key in both scripts, and search finds nearly all of them`() {
        val pairs =
            SyntheticPeople()
                .people()
                .take(SAMPLE)
                .flatMap { listOf(it.latinName.full to it.devanagariName.full) }
                .toSet()
        val sameKey = pairs.count { (latin, devanagari) -> NameNormaliser.normalise(latin).key == NameNormaliser.normalise(devanagari).key }
        val foundBothWays = pairs.count { (latin, devanagari) -> finds(latin, devanagari) && finds(devanagari, latin) }

        (sameKey.toDouble() / pairs.size) shouldBeGreaterThanOrEqual MIN_SAME_KEY
        (foundBothWays.toDouble() / pairs.size) shouldBeGreaterThanOrEqual MIN_FOUND
    }

    @Test
    fun `a name of nothing but punctuation has no key`() {
        shouldThrow<InvalidPatientName> { PatientName.of("'-") }
    }

    /** Whether searching for [typed] finds a patient registered as [registered], by word prefixes. */
    private fun finds(
        typed: String,
        registered: String,
    ): Boolean {
        val tokens = NameNormaliser.normalise(registered).tokens
        return NameNormaliser.normalise(typed).wordForms.all { forms -> forms.any { form -> tokens.any { it.startsWith(form) } } }
    }

    private companion object {
        const val SAMPLE = 3_000

        // Regression floors for the folding, which measured 0.77 and 0.84 over whole names when
        // it was written. The rest differ in real spelling, as Verma and वर्मा do, and matching
        // still scores them as similar.
        const val MIN_SAME_KEY = 0.75
        const val MIN_FOUND = 0.80
    }
}
