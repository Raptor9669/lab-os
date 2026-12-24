package com.labos.reporting.internal.domain

import com.labos.catalog.DisplayUnit
import com.labos.catalog.TestVersionDetails
import com.labos.identity.PractitionerId
import com.labos.identity.ReferringPractitioner
import com.labos.orders.OrderItemId
import com.labos.orders.VisitSummary
import com.labos.platform.Department
import com.labos.platform.RegistrationDocument
import com.labos.platform.UserId
import com.labos.results.EarlierResult
import com.labos.results.ReportedValue
import com.labos.results.ValueFlag
import com.labos.specimen.SampleRemark
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.util.UUID

/**
 * What a report's render model carries (plan §3.5, implementation guide §10.2): invented people,
 * values and placeholder ranges, not a medical report.
 */
@Verifies("REQ-REPT-003")
class ReportModelTest {
    @Test
    fun `it carries the lab, its registration, the patient, and each validated test with its sample and values`() {
        val model = ReportModel.of(ReportContentFixture.content(), preview = false)

        model.template shouldBe ReportTemplate.GENERAL
        model.lab shouldBe
            ReportModel.Lab(
                name = "Fixture Diagnostics",
                legalName = "Fixture Diagnostics Private Limited",
                site = "Fixture Diagnostics, Sector 14",
                address = listOf("12 Fixture Road, Sector 14", "Gurugram 122001"),
                registration = "CE Registration No. FIX/0001",
            )
        model.patient shouldBe ReportModel.Patient("Fixture Patient", "P-000001", "33 years", "Female", "MAIN-2612-0001")
        model.tests.single().let { test ->
            test.name shouldBe "Complete blood count"
            test.method shouldBe "Fixture method"
            test.sample shouldBe "Blood specimen (EDTA)"
            test.sampleId shouldBe "2612160001"
            test.collectedAt shouldBe "16-12-2026 09:12"
            test.receivedAt shouldBe "16-12-2026 09:42"
            test.lines shouldContainExactly
                listOf(
                    ReportModel.Line("Haemoglobin", "9.8", "g/dL", "12.0–15.5", "L"),
                    ReportModel.Line("Total leucocyte count", "7.50", "10³/µL", "4.00–11.00", ""),
                )
            test.lines.map { it.marked } shouldContainExactly listOf(true, false)
        }
        model.pending.shouldBeEmpty()
        model.preview shouldBe false
    }

    @Test
    @Verifies("REQ-REPT-037")
    fun `it carries a key to the marks it prints and the comment on each test's version, and hashes as before without them`() {
        val content = ReportContentFixture.content()
        val commented =
            content.copy(
                tests =
                    content.tests.map {
                        it.copy(version = it.version.copy(reportComment = "Placeholder comment"))
                    },
            )
        val unmarked =
            content.copy(
                tests =
                    content.tests.map { test ->
                        test.copy(
                            result =
                                test.result?.let {
                                    it.copy(
                                        values =
                                            it.values.filter { value ->
                                                value.flag == ValueFlag.NORMAL
                                            },
                                    )
                                },
                        )
                    },
            )

        ReportModel.of(content, preview = true).flagKey shouldContainExactly listOf("L below the reference interval")
        ReportModel.of(commented, preview = true).tests.single().comment shouldBe "Placeholder comment"
        val plain = ReportModel.of(unmarked, preview = true)
        plain.flagKey.shouldBeEmpty()
        JsonMapper().writeValueAsString(plain).let {
            it shouldNotContain "flagKey"
            it shouldNotContain "comment"
        }
    }

    @Test
    @Verifies("REQ-SPEC-022")
    fun `it says what was wrong with a sample accepted with remarks, and hashes as before without any`() {
        val content = ReportContentFixture.content()
        val remarked =
            content.copy(
                tests =
                    content.tests.map { test ->
                        test.copy(result = test.result?.copy(sampleRemarks = listOf(SampleRemark.HAEMOLYSED, SampleRemark.LOW_VOLUME)))
                    },
            )

        ReportModel.of(remarked, preview = true).tests.single().sampleRemarks shouldBe "haemolysed, less sample than required"
        JsonMapper().writeValueAsString(ReportModel.of(content, preview = true)) shouldNotContain "sampleRemarks"
    }

    @Test
    fun `a draft lists the tests not yet validated, and shows none of their values`() {
        val content = ReportContentFixture.content()
        val pending = content.tests.single().copy(result = content.tests.single().result?.copy(validatedAt = null, validatedBy = null))

        val model = ReportModel.of(content.copy(tests = listOf(pending)), preview = true)

        model.tests.shouldBeEmpty()
        model.pending shouldContainExactly listOf("Complete blood count")
        model.preview shouldBe true
    }

    @Test
    fun `the registration is printed only where the site's rule-pack requires it on reports, and the lab has given it`() {
        val content = ReportContentFixture.content()
        val noLaw = content.copy(rules = content.rules.copy(establishmentRegistration = null))
        val billsOnly = content.copy(rules = ReportContentFixture.rules(setOf(RegistrationDocument.BILL)))
        val notGiven = content.copy(site = content.site.copy(registrationNumber = null))

        ReportModel.of(noLaw, preview = true).lab.registration.shouldBeNull()
        ReportModel.of(billsOnly, preview = true).lab.registration.shouldBeNull()
        ReportModel.of(notGiven, preview = true).lab.registration.shouldBeNull()
        noLaw.missing.shouldBeEmpty()
        notGiven.missing shouldContainExactly listOf(MissingDetail.REGISTRATION_NUMBER)
        content.copy(site = content.site.copy(address = null)).missing shouldContainExactly listOf(MissingDetail.SITE_ADDRESS)
        ReportModel.of(content.copy(site = content.site.copy(address = null)), preview = true).lab.address.shouldBeEmpty()
    }

    @Test
    @Verifies("REQ-REPT-015")
    fun `an amended report says which version it replaces and why, and a first version says nothing`() {
        val content = ReportContentFixture.content()
        val amending =
            content.copy(
                report =
                    content.report.copy(
                        amendment = Amendment(1, "Haemoglobin was entered for the wrong sample", Instant.EPOCH, UserId(UUID.randomUUID())),
                    ),
            )

        ReportModel.of(amending, preview = true).amendment shouldBe
            ReportModel.Amendment(1, "Haemoglobin was entered for the wrong sample")
        ReportModel.of(content, preview = true).amendment.shouldBeNull()
    }

    @Test
    @Verifies("REQ-ORDR-006")
    fun `it names the referring doctor with their qualification, and no one when the patient came on their own`() {
        val content = ReportContentFixture.content()
        val referred =
            content.copy(
                visit =
                    content.visit.copy(
                        referringDoctor = ReferringPractitioner(PractitionerId(UUID.randomUUID()), "A. Fixture", "MBBS, MD"),
                    ),
            )
        val unqualified =
            content.copy(
                visit = content.visit.copy(referringDoctor = ReferringPractitioner(PractitionerId(UUID.randomUUID()), "B. Fixture", null)),
            )

        ReportModel.of(referred, preview = true).patient.referredBy shouldBe "Dr A. Fixture, MBBS, MD"
        ReportModel.of(unqualified, preview = true).patient.referredBy shouldBe "Dr B. Fixture"
        ReportModel.of(content, preview = true).patient.referredBy.shouldBeNull()
    }

    @Test
    @Verifies("REQ-ORDR-010")
    fun `a test sent out names the reference lab that did it, and a test done here names none`() {
        val content = ReportContentFixture.content()
        val sentOut =
            content.copy(tests = content.tests.map { it.copy(item = it.item.copy(sentOutTo = "Invented Reference Laboratory, Pune")) })

        ReportModel.of(sentOut, preview = true).tests.single().testedAt shouldBe "Invented Reference Laboratory, Pune"
        ReportModel.of(content, preview = true).tests.single().testedAt.shouldBeNull()
    }

    @Test
    @Verifies("REQ-RSLT-008")
    fun `an abnormal answer is marked A, and a narrative is printed across the row with its lines`() {
        val content = ReportContentFixture.content()
        val test = content.tests.single()
        val card =
            test.copy(
                version =
                    test.version.copy(
                        parameters =
                            listOf(
                                TestVersionDetails.Parameter(
                                    "CARD",
                                    "Card",
                                    null,
                                    null,
                                    emptyList(),
                                    answers = listOf(TestVersionDetails.Answer("Positive", abnormal = true)),
                                ),
                                TestVersionDetails.Parameter("NOTES", "Findings", null, null, emptyList(), narrative = true),
                            ),
                    ),
                result =
                    test.result?.copy(
                        values =
                            listOf(
                                ReportedValue("CARD", "Positive", null, ValueFlag.ABNORMAL, null, null),
                                ReportedValue("NOTES", "Line one\nLine two", null, null, null, null),
                            ),
                    ),
            )

        val lines = ReportModel.of(content.copy(tests = listOf(card)), preview = true).tests.single().lines

        lines.map { Triple(it.value, it.flag, it.narrative) } shouldContainExactly
            listOf(Triple("Positive", "A", false), Triple("Line one\nLine two", "", true))
    }

    @Test
    @Verifies("REQ-REPT-016")
    fun `earlier results head their columns with the date collected, and show each value in the same unit with its flag`() {
        val content = ReportContentFixture.content()
        val test = content.tests.single()
        val latest =
            EarlierResult(
                collectedAt = Instant.parse("2026-11-02T04:00:00Z"),
                values =
                    listOf(
                        ReportedValue("HB", "11.0", "g/dL", ValueFlag.LOW, null, null),
                        ReportedValue("TLC", "7.10", "10*3/uL", ValueFlag.NORMAL, null, null),
                    ),
                migrated = false,
            )
        // From the lab's earlier system, in another unit (ADR-093).
        val older =
            EarlierResult(
                collectedAt = Instant.parse("2026-08-14T04:00:00Z"),
                values = listOf(ReportedValue("HB", "110", "g/L", ValueFlag.NORMAL, null, null)),
                migrated = true,
            )
        val cumulative = content.copy(tests = listOf(test.copy(earlier = listOf(latest, older))))

        ReportModel.of(cumulative, preview = true).tests.single().let {
            it.earlier shouldContainExactly listOf("02-11-2026", "14-08-2026")
            it.lines.map { line -> line.earlier } shouldContainExactly listOf(listOf("11.0 L", ""), listOf("7.10", ""))
        }
        ReportModel.of(content, preview = true).tests.single().let {
            it.earlier.shouldBeEmpty()
            it.lines.flatMap { line -> line.earlier }.shouldBeEmpty()
        }
        JsonMapper().writeValueAsString(ReportModel.of(content, preview = true)) shouldNotContain "earlier"
    }

    @Test
    @Verifies("REQ-REPT-028")
    fun `a value compared with no range counts with a report's flagged values, so it is signed on its own`() {
        val content = ReportContentFixture.content()
        val result = checkNotNull(content.tests.single().result)

        fun flagged(vararg flags: ValueFlag?): Int {
            val values = flags.map { ReportedValue("HB", "13.0", "g/dL", it, null, null) }
            return ReportProgress.of(content.visit, listOf(result.copy(values = values))).flagged
        }

        flagged(ValueFlag.NORMAL, null) shouldBe 0
        flagged(ValueFlag.NOT_NUMERIC) shouldBe 1
        flagged(ValueFlag.NO_RANGE, ValueFlag.NORMAL) shouldBe 1
        flagged(ValueFlag.LOW, ValueFlag.CRITICAL_HIGH, ValueFlag.ABNORMAL, ValueFlag.NO_RANGE) shouldBe 4
    }

    @Test
    @Verifies("REQ-REPT-017")
    fun `a signed draft is an interim naming the tests to follow, and the version after it replaces the interim`() {
        val content = ReportContentFixture.content()
        val draft = content.copy(report = content.report.copy(status = ReportStatus.DRAFT, progress = ReportProgress(2, 1, 0)))
        val following = content.copy(report = content.report.copy(interimVersion = 1))

        ReportModel.of(draft, preview = false).interim shouldBe true
        ReportModel.of(draft, preview = true).interim shouldBe false
        ReportModel.of(following, preview = false).let {
            it.interim shouldBe false
            it.replacesInterim shouldBe 1
        }
        JsonMapper().writeValueAsString(ReportModel.of(content, preview = false)).let {
            it shouldNotContain "interim"
            it shouldNotContain "replacesInterim"
        }
    }

    @Test
    @Verifies("REQ-REPT-019")
    fun `by department, tests print under their department's heading in the catalogue's order, and together in the visit's`() {
        val content = ReportContentFixture.content()
        val cbc = content.tests.single()

        fun named(
            name: String,
            department: Department?,
        ) = cbc.copy(version = cbc.version.copy(name = name, department = department))
        val tests =
            listOf(
                named("Blood count", Department.HAEMATOLOGY),
                named("Glucose", Department.BIOCHEMISTRY),
                named("Urine routine", Department.CLINICAL_PATHOLOGY),
                named("Unplaced", null),
                named("ESR", Department.HAEMATOLOGY),
            )

        fun laidOut(layout: DepartmentLayout) =
            ReportModel.of(content.copy(tests = tests, settings = content.settings.copy(departments = layout)), preview = true)

        laidOut(DepartmentLayout.TOGETHER).let { model ->
            model.tests.map { it.name } shouldContainExactly listOf("Blood count", "Glucose", "Urine routine", "Unplaced", "ESR")
            model.tests.map { it.department }.forEach { it.shouldBeNull() }
            model.departmentPages shouldBe false
            JsonMapper().writeValueAsString(model).let {
                it shouldNotContain "department"
                it shouldNotContain "departmentPages"
            }
        }
        laidOut(DepartmentLayout.HEADED).let { model ->
            model.tests.map { it.name to it.department } shouldContainExactly
                listOf(
                    "Blood count" to "Haematology",
                    "ESR" to "Haematology",
                    "Urine routine" to "Clinical pathology",
                    "Glucose" to "Biochemistry",
                    "Unplaced" to "Other tests",
                )
            model.departmentPages shouldBe false
        }
        laidOut(DepartmentLayout.OWN_PAGE).departmentPages shouldBe true
    }

    @Test
    @Verifies("REQ-REPT-035")
    fun `a parameter with a display unit prints its value, range and earlier values in it, or none of them`() {
        val content = ReportContentFixture.content()
        val cbc = content.tests.single()
        val shown =
            cbc.copy(
                version =
                    cbc.version.copy(
                        parameters =
                            cbc.version.parameters.map {
                                if (it.code == "TLC") it.copy(displayUnit = DisplayUnit.CELLS_PER_CUMM) else it
                            },
                    ),
            )

        fun earlier(reported: String) =
            EarlierResult(
                Instant.parse("2026-11-02T03:42:00Z"),
                migrated = false,
                values = listOf(ReportedValue("TLC", reported, "10*3/uL", ValueFlag.HIGH, null, null)),
            )

        fun line(test: ReportTest) =
            ReportModel
                .of(content.copy(tests = listOf(test)), preview = false)
                .tests
                .single()
                .lines
                .last()

        line(shown.copy(earlier = listOf(earlier("12.10")))) shouldBe
            ReportModel.Line("Total leucocyte count", "7,500", "cells/cumm", "4,000–11,000", "", earlier = listOf("12,100 H"))
        // A line is in one unit: an earlier value that can't be converted keeps the whole of it in the lab's own.
        line(shown.copy(earlier = listOf(earlier("clumped")))) shouldBe
            ReportModel.Line("Total leucocyte count", "7.50", "10³/µL", "4.00–11.00", "", earlier = listOf("clumped H"))
        line(cbc).unit shouldBe "10³/µL"
    }

    @Test
    @Verifies("REQ-REPT-034")
    fun `a panel's tests print together under its name where its first one is, within each department`() {
        val content = ReportContentFixture.content()
        val cbc = content.tests.single()

        fun named(
            name: String,
            department: Department,
            panel: Int?,
        ) = cbc.copy(
            item = cbc.item.copy(id = OrderItemId(UUID.randomUUID()), panelLine = panel),
            version = cbc.version.copy(name = name, department = department),
        )
        val tests =
            listOf(
                named("Bilirubin", Department.BIOCHEMISTRY, 1),
                named("Blood count", Department.HAEMATOLOGY, null),
                named("Glucose", Department.BIOCHEMISTRY, null),
                named("Albumin", Department.BIOCHEMISTRY, 1),
                named("Clotting time", Department.HAEMATOLOGY, 1),
            )
        val visit = content.visit.copy(panels = listOf(VisitSummary.Panel(1, "Liver function tests")))

        fun laidOut(layout: DepartmentLayout) =
            ReportModel
                .of(content.copy(visit = visit, tests = tests, settings = content.settings.copy(departments = layout)), preview = true)
                .tests
                .map { it.name to it.panel }

        laidOut(DepartmentLayout.TOGETHER) shouldContainExactly
            listOf(
                "Bilirubin" to "Liver function tests",
                "Albumin" to "Liver function tests",
                "Clotting time" to "Liver function tests",
                "Blood count" to null,
                "Glucose" to null,
            )
        laidOut(DepartmentLayout.HEADED) shouldContainExactly
            listOf(
                "Blood count" to null,
                "Clotting time" to "Liver function tests",
                "Bilirubin" to "Liver function tests",
                "Albumin" to "Liver function tests",
                "Glucose" to null,
            )
        JsonMapper().writeValueAsString(ReportModel.of(content, preview = true)) shouldNotContain "panel"
    }

    @Test
    fun `a lab known by its legal name prints it once`() {
        val content = ReportContentFixture.content()
        val sameName = content.copy(lab = content.lab.copy(displayName = content.lab.legalName))

        ReportModel.of(sameName, preview = true).lab.legalName.shouldBeNull()
    }
}
