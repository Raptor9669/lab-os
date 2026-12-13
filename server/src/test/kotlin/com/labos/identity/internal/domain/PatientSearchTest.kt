package com.labos.identity.internal.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import java.util.UUID

class PatientSearchTest {
    @Test
    fun `a patient ID finds that patient`() {
        PatientQuery.of("P12345") shouldBe PatientQuery.ByNumber(PatientNumber.of(12_345))
    }

    @Test
    fun `a mobile number finds everyone with it`() {
        PatientQuery.of("+91 98765 43210") shouldBe PatientQuery.ByMobile(MobileNumber.of("9876543210"))
    }

    @Test
    fun `anything else is a name, in any script`() {
        val latin = PatientQuery.of("Sapna Sharma").shouldBeInstanceOf<PatientQuery.ByName>()
        val devanagari = PatientQuery.of("सपना शर्मा").shouldBeInstanceOf<PatientQuery.ByName>()

        latin.key shouldBe devanagari.key
        devanagari.wordPrefixes.size shouldBe 2
    }

    @Test
    fun `forms a shorter form already covers are left out`() {
        val query = PatientQuery.of("Sapna").shouldBeInstanceOf<PatientQuery.ByName>()

        query.wordPrefixes.single() shouldBe setOf("sapn")
    }

    @Test
    fun `searches that would match everyone or nobody are refused`() {
        listOf("", "  ", "Rahul 12", "R K", "a b c d e f", "x".repeat(PatientQuery.MAX_LENGTH + 1)).forEach {
            shouldThrow<InvalidSearchQuery> { PatientQuery.of(it) }
        }
    }

    @Test
    fun `a cursor reads back as it was written`() {
        val cursor = SearchCursor(0.4166667, UUID.fromString("0193b5a0-0000-7000-8000-000000000001"))

        SearchCursor.decode(cursor.encode()) shouldBe cursor
    }

    @Test
    fun `a cursor that wasn't written by a search is refused`() {
        listOf("", "not-base64!", "MTpub3Q6YW4taWQ", SearchCursor(0.5, UUID.randomUUID()).encode().drop(2)).forEach {
            shouldThrow<InvalidSearchCursor> { SearchCursor.decode(it) }
        }
    }
}
