package com.labos.results.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestCatalog
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestResults
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldNotContainAnyOf
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.put
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Ranges for a patient who knows only the year they were born (ADR-128). Invented patients, placeholder ranges. */
@IntegrationTest
internal class UncertainAgeApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-RSLT-029", "REQ-RSLT-021")
        fun `a value is read against no range while the patient may be of two, and again once their birth date is known`() {
            val lab = results.lab()
            val today = LocalDate.now(ZoneId.of("Asia/Kolkata"))
            val bornIn = today.year - ADULT_YEARS
            // The ranges part in the middle of the days they may have been born on.
            val parting = ChronoUnit.DAYS.between(LocalDate.of(bornIn, 7, 1), today).toInt()
            val test = labs.pricedTest(lab.tenant, "AGE", PRICE_PAISE, parameters = listOf(haemoglobinPartingAt(parting)))
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk, birthYear = bornIn)
            val tube = instruments.acceptedSample(lab.tenant, test, patient = patient)
            val id = results.await(lab.bench, tube.sampleId, count = 1).getValue("AGE")

            results.enter(lab.bench, id, "HB", version = 1, value = "11.5").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.flag") { value("no-range") }
                jsonPath("$.results[0].value.range.low") { doesNotExist() }
                jsonPath("$.patientAgeFromDays") { value(ChronoUnit.DAYS.between(LocalDate.of(bornIn, 12, 31), today)) }
                jsonPath("$.patientAgeToDays") { value(ChronoUnit.DAYS.between(LocalDate.of(bornIn, 1, 1), today)) }
                jsonPath("$.reviewNeeded") { value(true) }
            }

            // The day of the middle of the year is what the record already goes by: only its certainty changes.
            mvc
                .put("/api/v1/identity/patients/$patient/identity") {
                    with(desk)
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        json.writeValueAsString(
                            mapOf(
                                "fullName" to "Test Patient",
                                "sex" to "female",
                                "birth" to mapOf("dateOfBirth" to "$bornIn-07-01"),
                                "reason" to "Birth date read from an ID card",
                            ),
                        )
                }.andExpect { status { isOk() } }
            val reread = results.awaitDetails(lab.bench, id) { JsonPath.read<List<Any>>(it, "$.results[0].revisions").size == 2 }
            JsonPath.read<String>(reread, "$.results[0].value.flag") shouldBe "low"
            JsonPath.read<Map<String, Any>>(reread, "$").keys shouldNotContainAnyOf listOf("patientAgeFromDays", "patientAgeToDays")
        }

        private fun haemoglobinPartingAt(days: Int): Map<String, Any> {
            fun range(
                from: Int,
                to: Int?,
                low: String,
            ) = listOfNotNull(
                "sex" to "any",
                "ageFromDays" to from,
                to?.let { "ageToDays" to it },
                "low" to low,
                "high" to "15.5",
                "source" to "Placeholder",
            ).toMap()
            return TestCatalog.HAEMOGLOBIN + ("ranges" to listOf(range(0, days, low = "11"), range(days, null, low = "12")))
        }

        private companion object {
            const val ADULT_YEARS = 18
            const val PRICE_PAISE = 30_000L
        }
    }
