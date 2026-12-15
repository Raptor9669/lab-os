package com.labos.identity.internal.domain

import com.ibm.icu.lang.UScript
import com.ibm.icu.text.Transliterator
import java.util.Locale

/** A name in the forms search and matching use. */
data class NormalisedName(
    /** ISO 15924: Latn, Deva and so on. */
    val script: String,
    /** The name in lower-case ASCII Latin, as it is said: "राहुल शर्मा" is "rahul sarma". */
    val latin: String,
    /** The matching key: [latin] with spelling variants folded, "rahul sarm". */
    val key: String,
    /** For each word, every key it may be typed as. Name search finds a patient by these. */
    val wordForms: List<Set<String>>,
) {
    /** Every word form, which the database stores as the patient's name tokens. */
    val tokens: Set<String> get() = wordForms.flatMapTo(LinkedHashSet()) { it }
}

/**
 * Turns a name in any script into the forms matching needs (implementation guide §22.7).
 *
 * 1. Each word in an Indic script is transliterated with ICU to ISO 15919 Latin, which writes
 *    the inherent vowel of every consonant: राहुल is "rāhula". Hindi doesn't say most of them,
 *    so [Schwa] deletes the ones Hindi drops ("rāhul"). That rule has exceptions: Sanskrit names
 *    keep vowels it would drop, and some Latin spellings keep them too. So each word also keeps
 *    its other readings as word forms, and search finds any of them.
 * 2. Accents go, and letters are lower-cased ASCII. A word typed in Latin letters reads a
 *    final y as ī and ey as e ("Chaudhary", "Pandey").
 * 3. The key folds the spelling variants Indian names show across scripts and spellings:
 *    - long vowels written double: ee to i, oo to u ("Geeta", "गीता")
 *    - diphthongs Hindi says as plain vowels: ai to e ("Qureshi", "कुरैशी"), au and ou to o
 *      ("Gaurav", "Gourav")
 *    - iya written ia ("Bhatia", "भाटिया")
 *    - letters Devanagari often writes without a nukta: f to p, q to k, z to j; and w to v,
 *      x to ks
 *    - "ng" before a consonant or at the end, as in "Singh" against "सिंह" (siṁha)
 *    - aspirates and sh: bh, ch, dh, gh, jh, kh, ph, sh, th and nh lose the h
 *    - doubled letters ("Mohammed", "Siddharth", "Aarti")
 *    - a final a, which Latin spellings write for a long ā ("Sharma", "शर्मा")
 *
 * Search finds keys by the prefixes of their words, and matching scores whole keys by trigram
 * similarity, so the folding only has to bring variants close, not make them equal. Changing it
 * changes stored keys and tokens, so it comes with a migration that recomputes them.
 */
internal object NameNormaliser {
    private val toLatin = Transliterator.getInstance("Any-Latin")
    private val toAscii = Transliterator.getInstance("Latin-ASCII; Lower")
    private val toPlainLatin = Transliterator.getInstance("Latin-ASCII")

    /** The anusvara and candrabindu, as ICU writes them. Before most consonants they sound n. */
    private val NASALS = Regex("ṁ|ṃ|m̐")
    private val APOSTROPHES = Regex("['’ʼ]")
    private val NOT_ASCII_LETTERS = Regex("[^a-z]+")
    private val NOT_LETTERS = Regex("[^\\p{L}\\p{M}]+")
    private val SPACES = Regex("\\s+")
    private val NOT_PRINTABLE_LATIN = Regex("[^A-Za-z0-9.'-]+")

    /** Latin spellings write a final ī as y and a final e as ey: "Chaudhary", "Pandey". */
    private val LATIN_FINAL_VOWELS = listOf(Regex("ey$") to "e", Regex("(?<=[^aeiou])y$") to "i")

    private val FOLDS: List<Pair<Regex, String>> =
        listOf(
            Regex("ee") to "i",
            Regex("oo") to "u",
            Regex("ai") to "e",
            Regex("au|ou") to "o",
            Regex("iy(?=a)") to "i",
            Regex("f") to "p",
            Regex("q") to "k",
            Regex("z") to "j",
            Regex("w") to "v",
            Regex("x") to "ks",
            Regex("ng(?=[^aeiou]|$)") to "n",
            Regex("([bcdgjkpstn])h") to "$1",
            Regex("(.)\\1+") to "$1",
        )

    fun normalise(name: String): NormalisedName {
        val words = name.trim().split(SPACES).flatMap(::wordsOf)
        return NormalisedName(
            script = scriptOf(name),
            latin = words.joinToString(" ") { it.said },
            key = words.joinToString(" ") { fold(it.said) },
            wordForms = words.map { word -> word.readings.mapTo(LinkedHashSet()) { fold(it) } },
        )
    }

    /**
     * [name] in capital ASCII letters, for what can't print other scripts, such as label printers'
     * built-in fonts: a word typed in Latin letters as it was typed, with its accents dropped, and
     * a word in another script as it is said, "राहुल शर्मा" as "RAHUL SARMA".
     */
    fun inCapitalLatin(name: String): String =
        name
            .trim()
            .split(SPACES)
            .filter { it.isNotEmpty() }
            .joinToString(" ") { part ->
                if (isIndic(part)) {
                    wordsOf(part).joinToString(" ") { it.said }
                } else {
                    synchronized(toPlainLatin) { toPlainLatin.transliterate(part) }.replace(NOT_PRINTABLE_LATIN, "")
                }
            }.uppercase(Locale.ROOT)
            .trim()

    /** The script most of the name's letters are in, as an ISO 15924 code: Latn, Deva, Guru and so on. */
    fun scriptOf(name: String): String {
        val scripts =
            name
                .codePoints()
                .filter { Character.isLetter(it) }
                .map { UScript.getScript(it) }
                .toArray()
        val main = scripts.groupBy { it }.maxByOrNull { it.value.size }?.key ?: UScript.UNKNOWN
        return UScript.getShortName(main)
    }

    /** One word in lower-case ASCII: [said] the way it is said, and every way it may be read. */
    private data class Word(
        val said: String,
        val readings: Set<String>,
    )

    /** The words in one space-separated part of a name: "D'Souza-Rao" has two. */
    private fun wordsOf(part: String): List<Word> {
        return if (isIndic(part)) {
            val iso = synchronized(toLatin) { toLatin.transliterate(part) }.replace(APOSTROPHES, "")
            iso.split(NOT_LETTERS).filter { it.isNotEmpty() }.map { indicWord(it) }
        } else {
            ascii(part).split(NOT_ASCII_LETTERS).filter { it.isNotEmpty() }.map { latinWord(it) }
        }
    }

    private fun isIndic(part: String): Boolean =
        part.codePoints().anyMatch {
            Character.isLetter(it) &&
                UScript.getScript(it) != UScript.LATIN
        }

    /** A word ICU transliterated from an Indic script: said without the vowels Hindi drops. */
    private fun indicWord(iso: String): Word {
        val phones = Schwa.isoPhones(iso)
        val said = ascii(Schwa.render(Schwa.delete(phones, beforeClusters = false)))
        val readings = setOf(said, ascii(Schwa.render(phones)), ascii(Schwa.render(Schwa.delete(phones, beforeClusters = true))))
        return Word(said, readings)
    }

    /** A word typed in Latin letters: said as written, and also read without its short a's ("Kamala", "Kamla"). */
    private fun latinWord(typed: String): Word {
        val said = LATIN_FINAL_VOWELS.fold(typed) { word, (pattern, replacement) -> pattern.replace(word, replacement) }
        val phones = Schwa.latinPhones(said)
        val readings =
            setOf(
                said,
                Schwa.render(Schwa.delete(phones, beforeClusters = false)),
                Schwa.render(Schwa.delete(phones, beforeClusters = true)),
            )
        return Word(said, readings)
    }

    private fun ascii(text: String): String {
        val nasalised = NASALS.replace(text, "n")
        return synchronized(toAscii) { toAscii.transliterate(nasalised) }.replace(APOSTROPHES, "")
    }

    private fun fold(word: String): String {
        val folded = FOLDS.fold(word) { text, (pattern, replacement) -> pattern.replace(text, replacement) }
        return if (folded.length > 2 && folded.endsWith('a')) folded.dropLast(1) else folded
    }
}

/**
 * Hindi schwa deletion (Ohala, 1983): the inherent vowel a is dropped at the end of a word, and
 * inside it between a vowel and a consonant on the left and a consonant and a vowel on the right
 * (VC_CV), working from the right. कमला (kamalā) is said "kamlā", सपना (sapanā) "sapnā".
 */
internal object Schwa {
    sealed interface Phone {
        val text: String
    }

    data class Vowel(
        override val text: String,
        /** Only a short a can be an inherent vowel, and so be dropped. */
        val inherent: Boolean,
    ) : Phone

    data class Consonant(
        override val text: String,
    ) : Phone

    /** An anusvara or candrabindu: it nasalises the vowel before it, which therefore stays. */
    data class Nasal(
        override val text: String,
    ) : Phone

    private const val COMBINING_RING_BELOW = '̥'
    private const val COMBINING_CANDRABINDU = '̐'
    private const val ISO_VOWELS = "aāiīuūeēoōïü"
    private const val LATIN_VOWELS = "aeiou"

    /** Phones of ISO 15919 text: a letter with its combining marks, or an aspirate such as "kh". */
    private val ISO_PHONE = Regex("(?:ai|au|[kgcjṭḍtdpbṛ]h|\\P{M})\\p{M}*")

    /** Phones of lower-case ASCII as Indian names are spelled: "sh", "aa" and "ee" are one sound each. */
    private val LATIN_PHONE = Regex("aa|ee|oo|ai|au|[bcdgjkpst]h|.")

    fun isoPhones(iso: String): List<Phone> =
        ISO_PHONE
            .findAll(iso.lowercase())
            .map { match ->
                val text = match.value
                when {
                    text == "ṁ" || text == "ṃ" || (text.first() == 'm' && COMBINING_CANDRABINDU in text) -> Nasal(text)
                    text == "ai" || text == "au" -> Vowel(text, inherent = false)
                    text.first() in ISO_VOWELS -> Vowel(text, inherent = text == "a")
                    text.first() in "rl" && COMBINING_RING_BELOW in text -> Vowel(text, inherent = false)
                    else -> Consonant(text)
                }
            }.toList()

    /**
     * Phones of a word typed in Latin letters. Any short a inside it may be an inherent vowel,
     * but a final one never is: Latin spellings write a final vowel only when it is said, so कमल
     * is "Kamal" and कमला "Kamala".
     */
    fun latinPhones(ascii: String): List<Phone> {
        val phones = LATIN_PHONE.findAll(ascii).map { it.value }.toList()
        return phones.mapIndexed { index, text ->
            when {
                text.length == 1 && text.first() in LATIN_VOWELS -> Vowel(text, inherent = text == "a" && index < phones.lastIndex)
                text.first() in LATIN_VOWELS -> Vowel(text, inherent = false)
                else -> Consonant(text)
            }
        }
    }

    /**
     * [phones] without the inherent vowels Hindi drops. With [beforeClusters], also those before
     * two or more consonants, as Punjabi names written in Devanagari read: गुरप्रीत, "Gurpreet".
     */
    fun delete(
        phones: List<Phone>,
        beforeClusters: Boolean,
    ): List<Phone> {
        val result = phones.toMutableList()
        if (result.size > 1 && result.last().isInherent() && result.dropLast(1).any { it is Vowel }) result.removeAt(result.lastIndex)
        for (i in result.lastIndex - 1 downTo 2) {
            if (result[i].isInherent() && afterVowelAndConsonant(result, i) && beforeConsonantsAndVowel(result, i, beforeClusters)) {
                result.removeAt(i)
            }
        }
        return result
    }

    fun render(phones: List<Phone>): String = phones.joinToString("") { it.text }

    private fun Phone.isInherent(): Boolean = this is Vowel && inherent

    private fun afterVowelAndConsonant(
        phones: List<Phone>,
        i: Int,
    ): Boolean = phones[i - 1] is Consonant && phones[i - 2] is Vowel

    private fun beforeConsonantsAndVowel(
        phones: List<Phone>,
        i: Int,
        clusters: Boolean,
    ): Boolean {
        val after = phones.subList(i + 1, phones.size)
        if (after.firstOrNull() !is Consonant) return false
        val consonants = after.takeWhile { it !is Vowel }.size
        return consonants < after.size && (consonants == 1 || clusters)
    }
}
