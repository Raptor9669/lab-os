package com.labos.reporting.internal.domain

import com.fasterxml.jackson.annotation.JsonInclude
import com.labos.platform.Department
import com.labos.platform.IST
import com.labos.platform.LabDetails
import com.labos.platform.RegistrationDocument
import com.labos.platform.RulePack
import com.labos.platform.SiteDetails
import com.labos.quality.ReportAccreditation
import com.labos.results.EarlierResult
import com.labos.results.ReportedValue
import com.labos.results.ValueFlag

/**
 * A report as its template shows it (implementation guide §10.2, ADR-046): built once, with every
 * value already formatted, so the template only loops and branches over it. It carries what plan
 * §3.5 requires a report to show; a signed version adds the signatory's block, the time it was
 * authorised and the QR code that leads to its verification page (ADR-048).
 */
data class ReportModel(
    val template: ReportTemplate,
    val lab: Lab,
    val patient: Patient,
    val tests: List<Test>,
    /** The names of the visit's tests that aren't validated yet, which only a draft has. */
    val pending: List<String>,
    /** Whether it is a preview, which never passes for a report: every page says so. */
    val preview: Boolean,
    /** The signatory's block, on a version being signed; a preview has none. */
    val signature: Signature? = null,
    /**
     * Those who co-sign it, in the order they are named (ADR-106); left out of the JSON when one
     * signatory signs it all, so such a report hashes as before.
     */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val coSignatories: List<CoSignatory> = emptyList(),
    /** What the report says of the amendment it is, while one is under way (ADR-073). */
    val amendment: Amendment? = null,
    /**
     * Whether it is signed with some of its tests still to come, which [pending] names (ADR-076).
     * Left out of the model's JSON when false, so a full report hashes as before.
     */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val interim: Boolean = false,
    /** The interim version it replaces, when one was signed before it (ADR-076); left out of the JSON when null. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val replacesInterim: Int? = null,
    /**
     * Whether it is a copy for the lab's pre-printed letterhead: no running header, the lab's
     * registration in the page instead (ADR-077). Never signed; left out of the JSON when false.
     */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val letterhead: Boolean = false,
    /** Whether each department starts a page of its own (ADR-078); left out of the JSON when false. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val departmentPages: Boolean = false,
    /**
     * The NABL accreditation the report claims, when a test it did is in scope (ADR-084); left out
     * of the JSON when it claims none, so a report without one hashes as before.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val accreditation: Accreditation? = null,
    /**
     * What each mark the report prints beside a value says, such as `L below the reference interval`
     * (ADR-131); left out of the JSON when it marks none.
     */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val flagKey: List<String> = emptyList(),
    /**
     * The tests an amendment withdrew from an earlier version, each with why (ADR-141); left out of
     * the JSON when there are none.
     */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val withdrawn: List<Withdrawn> = emptyList(),
    /** The version it replaces, when the lab voided that one (ADR-141); left out of the JSON when null. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val replacesVoided: Int? = null,
    /**
     * What every page of a copy of a version no longer in force says across it, such as `REPLACED`
     * (ADR-151). Only a copy has one, never a version being signed; left out of the JSON when null.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val outOfForce: String? = null,
    /**
     * How the lab has its reports look (ADR-155); left out of the JSON when it has changed nothing, so
     * such a report hashes as before.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val appearance: Appearance? = null,
    /** What the signatory wrote on this patient's report (ADR-157); left out of the JSON when null. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val comment: String? = null,
) {
    init {
        require(!(preview && signature != null)) { "A preview is never signed" }
        require(coSignatories.isEmpty() || signature?.departments != null) { "Co-signatories join a signatory who signs for departments" }
    }

    /** The NABL symbol, as a PNG data URI, and the certificate number it prints with (ADR-084). */
    data class Accreditation(
        val certificate: String,
        val symbol: String,
    ) {
        override fun toString(): String = "Accreditation(certificate=$certificate)"

        companion object {
            fun of(claim: ReportAccreditation): Accreditation =
                Accreditation(claim.certificateNumber, ReportFormat.pngDataUri(claim.symbol))
        }
    }

    /** What the lab chose of a report's look that isn't the default (ADR-155); each left out of the JSON when it is. */
    data class Appearance(
        /** Where the lab's logo is stored: the renderer reads it, so no report's model carries the image itself. */
        @get:JsonInclude(JsonInclude.Include.NON_NULL)
        val logo: String? = null,
        @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
        val serif: Boolean = false,
        @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
        val signatureRight: Boolean = false,
        @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
        val symbolLeft: Boolean = false,
        @get:JsonInclude(JsonInclude.Include.NON_NULL)
        val footer: String? = null,
    ) {
        companion object {
            /** [chosen] as the template takes it; null when it is all the default. */
            fun of(chosen: ReportAppearance): Appearance? =
                Appearance(
                    logo = chosen.logo?.file?.key,
                    serif = chosen.typeface == Typeface.SERIF,
                    signatureRight = chosen.signatureSide == PageSide.RIGHT,
                    symbolLeft = chosen.symbolSide == PageSide.LEFT,
                    footer = chosen.footer,
                ).takeIf { it != Appearance() }
        }
    }

    /** A test that an earlier version carried and the lab has withdrawn (ADR-141). */
    data class Withdrawn(
        val name: String,
        val reason: String,
    ) {
        override fun toString(): String = "Withdrawn"
    }

    /** An amended report's notice (plan §3.5): the version it replaces, and why. */
    data class Amendment(
        val replaces: Int,
        val reason: String,
    )

    /** Who signs the report, with what standing, when, and where anyone can check it (plan §3.5, guide §10.6). */
    data class Signature(
        /** The name the signatory's council registers them under. */
        val signatory: String,
        /** Their postgraduate qualifications, such as `MD (Pathology)`. */
        val qualifications: String,
        /** Their council and registration number. */
        val registration: String,
        /** When they authorised it, in IST. */
        val authorisedAt: String,
        /** The departments they sign for, when others co-sign the rest (ADR-106); null when they sign alone. */
        @get:JsonInclude(JsonInclude.Include.NON_NULL)
        val departments: String? = null,
        /** The verification page's address, which the QR code carries. */
        val verificationUrl: String,
        /** The QR code, as an SVG data URI. */
        val qrCode: String,
    ) {
        override fun toString(): String = "Signature(authorisedAt=$authorisedAt)"
    }

    /** A colleague who co-signs the departments outside the first signatory's subjects (ADR-106). */
    data class CoSignatory(
        val signatory: String,
        val qualifications: String,
        val registration: String,
        /** The departments they sign for. */
        val departments: String,
    )

    data class Lab(
        /** The name staff and patients know it by. */
        val name: String,
        /** The name it is registered under, when that is another. */
        val legalName: String?,
        val site: String,
        /** The site's postal address, a line each; empty until the lab admin sets it. */
        val address: List<String>,
        /**
         * The label and number of its registration, such as `CE Registration No. HR/GGN/2026/0142`,
         * where its rule-pack requires one on reports.
         */
        val registration: String?,
    ) {
        companion object {
            /** [lab] as a report of its [site] names it, with the registration [rules] have reports show. */
            fun of(
                lab: LabDetails,
                site: SiteDetails,
                rules: RulePack,
            ): Lab =
                Lab(
                    name = lab.displayName,
                    legalName = lab.legalName.takeIf { it != lab.displayName },
                    site = site.name,
                    address = site.address?.lines().orEmpty(),
                    registration =
                        rules.establishmentRegistration
                            ?.takeIf { rules.showsRegistrationOn(RegistrationDocument.REPORT) }
                            ?.let { rule -> site.registrationNumber?.let { "${rule.label} $it" } },
                )
        }
    }

    data class Patient(
        val name: String,
        val number: String,
        /** The age on the day the first sample was collected, as `34 years`. */
        val age: String,
        val sex: String,
        val visit: String,
        /**
         * Who referred the patient, as `Dr A. Mehta, MBBS, MD`; null when they came on their own
         * (ADR-057). Left out of the model's JSON when null, so a report without one hashes as before.
         */
        @get:JsonInclude(JsonInclude.Include.NON_NULL)
        val referredBy: String? = null,
    )

    data class Test(
        val name: String,
        val method: String?,
        /** What the sample was, its tube and when it was taken, as `Plasma specimen (fluoride), fasting` (ADR-131). */
        val sample: String,
        val sampleId: String,
        val collectedAt: String,
        /** When the lab accepted the sample. */
        val receivedAt: String,
        val lines: List<Line>,
        /** The reference lab that did the test, with its city, when it was sent out (ADR-066). */
        val testedAt: String? = null,
        /**
         * When each earlier result shown was collected, the latest first: a cumulative report's
         * columns (ADR-075). Left out of the model's JSON when empty, so a report without them hashes as before.
         */
        @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
        val earlier: List<String> = emptyList(),
        /**
         * Its department, as the heading the report prints above the department's first test, when
         * the lab lays reports out by department (ADR-078); left out of the JSON when null.
         */
        @get:JsonInclude(JsonInclude.Include.NON_NULL)
        val department: String? = null,
        /**
         * The panel it is reported in, as the heading the report prints above the panel's first test
         * (ADR-113); left out of the JSON when null, so a report without panels hashes as before.
         */
        @get:JsonInclude(JsonInclude.Include.NON_NULL)
        val panel: String? = null,
        /**
         * Whether it is outside the scope of the accreditation the report claims, so it prints marked
         * (ADR-084); only a report that claims one marks any. Left out of the JSON when false.
         */
        @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
        val outsideScope: Boolean = false,
        /**
         * What the lab says of the test under its values, the same on every report (ADR-131); left out
         * of the JSON when null.
         */
        @get:JsonInclude(JsonInclude.Include.NON_NULL)
        val comment: String? = null,
        /**
         * What was wrong with the sample when the lab accepted it, as `haemolysed, lipaemic` (ADR-145);
         * left out of the JSON when null.
         */
        @get:JsonInclude(JsonInclude.Include.NON_NULL)
        val sampleRemarks: String? = null,
    )

    /** One parameter's value, as the report prints it. */
    data class Line(
        val name: String,
        val value: String,
        val unit: String,
        val range: String,
        /** `L` or `H` for a value outside its range, `A` for an abnormal answer, else empty. */
        val flag: String,
        /** A narrative, such as a smear's findings, printed across the row with its line breaks (ADR-067). */
        val narrative: Boolean = false,
        /**
         * The parameter's value in each of [Test.earlier], with its flag; empty where that result has
         * none in this unit. Left out of the model's JSON when empty.
         */
        @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
        val earlier: List<String> = emptyList(),
    ) {
        val marked: Boolean get() = flag.isNotEmpty()
    }

    companion object {
        /**
         * The model of [content], as a [preview] or, being signed, as the report itself with its
         * [signature] and those of its [coSignatories] (ADR-106).
         */
        fun of(
            content: ReportContent,
            preview: Boolean,
            signature: Signature? = null,
            coSignatories: List<CoSignatory> = emptyList(),
        ): ReportModel {
            val visit = content.visit
            val validated = content.tests.filter { it.validated }
            val firstCollection = content.tests.mapNotNull { it.result?.collectedAt }.minOrNull()
            val inScope = content.accreditation?.let { claim -> validated.filter { claim.covers(it) }.map { it.item.id }.toSet() }.orEmpty()
            return ReportModel(
                template = ReportTemplate.GENERAL,
                lab = Lab.of(content.lab, content.site, content.rules),
                patient =
                    Patient(
                        name = visit.patientName,
                        number = visit.patientNumber,
                        age =
                            firstCollection?.let { ReportFormat.age(visit.patientBirthDate, it.atZone(IST).toLocalDate()) }.orEmpty(),
                        sex = ReportFormat.sex(visit.patientSex),
                        visit = visit.number,
                        referredBy = visit.referringDoctor?.let { ReportFormat.practitioner(it.fullName, it.qualification) },
                    ),
                tests =
                    ordered(validated, content.settings.departments).map { (source, test) ->
                        test.copy(
                            panel = source.item.panelLine?.let { line -> visit.panels.first { it.line == line }.name },
                            outsideScope = inScope.isNotEmpty() && source.item.id !in inScope,
                        )
                    },
                pending = content.tests.filterNot { it.validated }.map { it.version.name },
                preview = preview,
                signature = signature,
                coSignatories = coSignatories,
                amendment = content.amendment,
                // Only signing renders a draft as anything but a preview, and it signs a draft only as an interim.
                interim = !preview && content.report.status == ReportStatus.DRAFT,
                replacesInterim = content.report.interimVersion,
                departmentPages = content.settings.departments == DepartmentLayout.OWN_PAGE,
                accreditation = content.accreditation?.takeIf { inScope.isNotEmpty() }?.let(Accreditation::of),
                flagKey = ReportFormat.flagKey(validated.flatMap { it.marks() }),
                withdrawn = visit.withdrawn.map { Withdrawn(it.testName, it.reason) },
                replacesVoided = content.replacesVoided,
                appearance = Appearance.of(content.settings.appearance),
                comment = content.report.comment?.text,
            )
        }

        /** Whether [test] is one the lab did that the accreditation's scope names: never a test sent out (ADR-066). */
        private fun ReportAccreditation.covers(test: ReportTest): Boolean = test.item.sentOutTo == null && test.version.testId in scope

        /**
         * [tests] as the report prints them: in the visit's order, or, by department, in the order of
         * [Department]'s entries, each named, and in the visit's order within it (ADR-078). The tests
         * of a panel come together where its first one is (ADR-113).
         */
        private fun ordered(
            tests: List<ReportTest>,
            layout: DepartmentLayout,
        ): List<Pair<ReportTest, Test>> =
            if (layout == DepartmentLayout.TOGETHER) {
                tests.panelsTogether().map { it to test(it) }
            } else {
                tests
                    .groupBy { it.version.department }
                    .toSortedMap(nullsLast(compareBy { it.ordinal }))
                    .flatMap { (department, ofDepartment) ->
                        ofDepartment.panelsTogether().map { it to test(it).copy(department = ReportFormat.department(department)) }
                    }
            }

        /** The marks of the test's values, and of the earlier ones shown beside them. */
        private fun ReportTest.marks(): List<ValueFlag> =
            (result?.values.orEmpty() + earlier.flatMap { it.values }).mapNotNull { it.flag }

        private fun List<ReportTest>.panelsTogether(): List<ReportTest> =
            groupBy { it.item.panelLine?.toString() ?: it.item.id }.values.flatten()

        private fun test(test: ReportTest): Test {
            val result = checkNotNull(test.result) { "A validated test has its result" }
            val values = result.values.associateBy { it.parameterCode }
            return Test(
                name = test.version.name,
                method = test.version.method,
                sample = ReportFormat.sample(test.version.specimens, test.tube, test.version.timing),
                sampleId = result.sampleId,
                collectedAt = ReportFormat.dateTime(result.collectedAt),
                receivedAt = ReportFormat.dateTime(result.receivedAt),
                testedAt = test.item.sentOutTo,
                comment = test.version.reportComment,
                sampleRemarks = ReportFormat.sampleRemarks(result.sampleRemarks),
                earlier = test.earlier.map { ReportFormat.date(it.collectedAt) },
                lines =
                    test.version.parameters.mapNotNull { parameter ->
                        values[parameter.code]?.let { value ->
                            val earlier = test.earlier.map { earlierValue(it, value) }
                            val units = LineUnits.of(parameter, value, earlier.filterNotNull())
                            Line(
                                name = parameter.name,
                                value = units.value(value.reported),
                                unit = units.printed,
                                range = ReportFormat.range(value.rangeLow?.let(units::limit), value.rangeHigh?.let(units::limit)),
                                flag = ReportFormat.flag(value.flag),
                                narrative = parameter.narrative,
                                earlier = if (parameter.narrative) emptyList() else earlier.map { flagged(it, units) },
                            )
                        }
                    },
            )
        }

        /** [current]'s parameter as [earlier] reported it, if in the same unit. */
        private fun earlierValue(
            earlier: EarlierResult,
            current: ReportedValue,
        ): ReportedValue? = earlier.values.firstOrNull { it.parameterCode == current.parameterCode && it.unit == current.unit }

        /** [earlier] as its column prints it: its value in the line's [units], with its flag; empty for none. */
        private fun flagged(
            earlier: ReportedValue?,
            units: LineUnits,
        ): String =
            earlier
                ?.let { listOf(units.value(it.reported), ReportFormat.flag(it.flag)).filter(String::isNotEmpty).joinToString(" ") }
                .orEmpty()
    }
}

/** A tested template a report is rendered with, at its version (implementation guide §10.2). */
enum class ReportTemplate(
    val id: String,
    val version: Int,
) {
    /**
     * For every department, until each has its own (Phase 1, September). Version 2 adds the
     * signatory's block, the time authorised and the verification QR code (ADR-048); version 3
     * names the reference lab that did a test sent out (ADR-066); version 4 marks an abnormal
     * answer A and prints a narrative with its line breaks (ADR-067); version 5 marks a critical
     * value LL or HH (ADR-068); version 6 says an amended report is one, which version it replaces
     * and why (ADR-073); version 7 shows the patient's earlier results beside each test's, when the
     * lab shows them (ADR-075); version 8 says an interim report is one, with the tests to come, and
     * which interim version a report replaces (ADR-076); version 9 prints a copy for the lab's
     * pre-printed letterhead (ADR-077); version 10 lays tests out by department when the lab asks (ADR-078);
     * version 11 prints the NABL symbol and certificate number when a test is in scope, and marks the
     * tests outside it (ADR-084); version 12 prints each co-signatory's block, with the departments
     * each signatory signs for (ADR-106); version 13 prints a panel's tests together under its name
     * (ADR-113), and a count in the display unit its test's version has (ADR-114); version 14 prints
     * what the sample was and when it was taken, the lab's comment on a test and a key to the marks,
     * and names the patient and the visit at the foot of every page of every copy (ADR-131); version
     * 15 names the tests an amendment withdrew, and the voided version a report replaces (ADR-141);
     * version 16 says what was wrong with a sample accepted with remarks (ADR-145); version 17 prints the
     * lab's logo, typeface and footer, and the signature and NABL symbol on the side it chose (ADR-155).
     */
    GENERAL("general", 17),
}
