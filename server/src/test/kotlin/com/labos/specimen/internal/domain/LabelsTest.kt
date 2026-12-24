package com.labos.specimen.internal.domain

import com.labos.catalog.CollectionMoment
import com.labos.catalog.CollectionTiming
import com.labos.catalog.TestVersionId
import com.labos.catalog.Tube
import com.labos.identity.BornBetween
import com.labos.identity.PatientId
import com.labos.identity.Sex
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.specimen.SpecimenId
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldHaveMaxLength
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@Verifies("REQ-SPEC-005")
internal class LabelsTest {
    @Test
    fun `a label shows two patient identifiers, the sample ID, the tube, its tests and the visit`() {
        val visit = visit()
        val specimen = specimen(visit, position = 2, items = visit.items.take(2).map { it.id })

        Labels.of(specimen, samples = 3, visit, "RAHUL SHARMA", TODAY) shouldBe
            Label(
                name = "RAHUL SHARMA",
                patient = "P00000123 M 36Y",
                sampleId = "0000000013",
                tube = "EDTA",
                tests = "CBC ESR",
                visit = "MAIN-261215-0042 2/3",
            )
    }

    @Test
    @Verifies("REQ-SPEC-020")
    fun `a sample taken at a set time says so before its tests`() {
        fun tests(
            moment: CollectionMoment,
            minutes: Int? = null,
        ) = Labels.tests(listOf("GLU"), Labels.timing(CollectionTiming(moment, minutes)))

        tests(CollectionMoment.FASTING) shouldBe "FASTING GLU"
        tests(CollectionMoment.BEFORE_DOSE) shouldBe "BEFORE DOSE GLU"
        tests(CollectionMoment.AFTER_MEAL, 120) shouldBe "2H AFTER MEAL GLU"
        tests(CollectionMoment.AFTER_DOSE, 90) shouldBe "90M AFTER DOSE GLU"
        val many = Labels.tests(listOf("GLU", "INSULIN", "CPEPTIDE"), "1440M AFTER DOSE")
        many shouldBe "1440M AFTER DOSE GLU +2"
        many shouldHaveMaxLength Labels.TESTS_LENGTH
    }

    @Test
    fun `an age is given in its largest whole unit`() {
        Labels.age(LocalDate.of(1990, 12, 15), TODAY) shouldBe "36Y"
        Labels.age(LocalDate.of(1990, 12, 16), TODAY) shouldBe "35Y"
        Labels.age(LocalDate.of(2026, 4, 1), TODAY) shouldBe "8M"
        Labels.age(LocalDate.of(2026, 12, 3), TODAY) shouldBe "12D"
        Labels.age(TODAY, TODAY) shouldBe "0D"
        Labels.sex(Sex.FEMALE) shouldBe "F"
        Labels.sex(Sex.OTHER) shouldBe "O"
    }

    @Test
    fun `a long name and a long list of tests are cut to fit, saying how many tests are left out`() {
        val visit = visit()
        Labels.of(specimen(visit), 1, visit, "VENKATA LAKSHMI NARASIMHA RAO", TODAY).name shouldBe "VENKATA LAKSHMI NARASI"

        Labels.tests(listOf("CBC", "ESR")) shouldBe "CBC ESR"
        val many = listOf("CBC", "ESR", "LFT", "KFT", "LIPID", "TSH", "HBA1C", "VITD", "B12")
        Labels.tests(many) shouldBe "CBC ESR LFT KFT LIPID TSH +3"
        Labels.tests(many) shouldHaveMaxLength Labels.TESTS_LENGTH
        Labels.tests(listOf("X".repeat(40))) shouldBe "X".repeat(Labels.TESTS_LENGTH)
    }

    private fun visit(): VisitSummary {
        val tests = listOf("CBC", "ESR", "LFT")
        return VisitSummary(
            id = VisitId(UUID.randomUUID()),
            siteId = SiteId(UUID.randomUUID()),
            number = "MAIN-261215-0042",
            patientId = PatientId(UUID.randomUUID()),
            patientNumber = "P00000123",
            patientName = "Rahul Sharma",
            patientSex = Sex.MALE,
            patientBirthDate = LocalDate.of(1990, 7, 1),
            patientBirthDateApproximate = true,
            patientBorn = BornBetween(LocalDate.of(1990, 1, 1), LocalDate.of(1990, 12, 31)),
            items =
                tests.mapIndexed { index, code ->
                    VisitSummary.Item(
                        id = OrderItemId(UUID.randomUUID()),
                        line = index + 1,
                        testVersionId = TestVersionId(UUID.randomUUID()),
                        testCode = code.lowercase(),
                        testName = "Test $code",
                        amount = Paise(10_000),
                    )
                },
        )
    }

    private fun specimen(
        visit: VisitSummary,
        position: Int = 1,
        items: List<OrderItemId> = visit.items.map { it.id },
    ) = Specimen(
        id = SpecimenId(UUID.randomUUID()),
        siteId = visit.siteId,
        sampleId = SampleId.of(1),
        visitId = visit.id,
        position = position,
        tube = Tube.EDTA,
        items = items,
        status = SpecimenStatus.LABELLED,
        labelled = Step(Instant.parse("2026-12-15T05:00:00Z"), null),
    )

    private companion object {
        val TODAY: LocalDate = LocalDate.of(2026, 12, 15)
    }
}
