package com.labos.reporting.internal.domain

import com.fasterxml.jackson.annotation.JsonInclude
import com.labos.platform.Department
import com.labos.platform.IST
import com.labos.platform.RegistrationDocument
import com.labos.quality.ReportAccreditation
import com.labos.results.EarlierResult
import com.labos.results.ReportedValue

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
    )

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
        /** The tube the sample was collected in. */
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
         * Whether it is outside the scope of the accreditation the report claims, so it prints marked
         * (ADR-084); only a report that claims one marks any. Left out of the JSON when false.
         */
        @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
        val outsideScope: Boolean = false,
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
                lab = lab(content),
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
                        test.copy(outsideScope = inScope.isNotEmpty() && source.item.id !in inScope)
                    },
                pending = content.tests.filterNot { it.validated }.map { it.version.name },
                preview = preview,
                signature = signature,
                coSignatories = coSignatories,
                amendment = content.report.amendment?.let { Amendment(it.replaces, it.reason) },
                // Only signing renders a draft as anything but a preview, and it signs a draft only as an interim.
                interim = !preview && content.report.status == ReportStatus.DRAFT,
                replacesInterim = content.report.interimVersion,
                departmentPages = content.settings.departments == DepartmentLayout.OWN_PAGE,
                accreditation =
                    content.accreditation?.takeIf { inScope.isNotEmpty() }?.let {
                        Accreditation(it.certificateNumber, ReportFormat.pngDataUri(it.symbol))
                    },
            )
        }

        /** Whether [test] is one the lab did that the accreditation's scope names: never a test sent out (ADR-066). */
        private fun ReportAccreditation.covers(test: ReportTest): Boolean = test.item.sentOutTo == null && test.version.testId in scope

        /**
         * [tests] as the report prints them: in the visit's order, or, by department, in the order of
         * [Department]'s entries, each named, and in the visit's order within it (ADR-078).
         */
        private fun ordered(
            tests: List<ReportTest>,
            layout: DepartmentLayout,
        ): List<Pair<ReportTest, Test>> =
            if (layout == DepartmentLayout.TOGETHER) {
                tests.map { it to test(it) }
            } else {
                tests
                    .sortedBy { it.version.department?.ordinal ?: Int.MAX_VALUE }
                    .map { it to test(it).copy(department = ReportFormat.department(it.version.department)) }
            }

        private fun lab(content: ReportContent): Lab {
            val registration =
                content.rules.establishmentRegistration
                    ?.takeIf { content.rules.showsRegistrationOn(RegistrationDocument.REPORT) }
                    ?.let { rule -> content.site.registrationNumber?.let { "${rule.label} $it" } }
            return Lab(
                name = content.lab.displayName,
                legalName = content.lab.legalName.takeIf { it != content.lab.displayName },
                site = content.site.name,
                address = content.site.address?.lines().orEmpty(),
                registration = registration,
            )
        }

        private fun test(test: ReportTest): Test {
            val result = checkNotNull(test.result) { "A validated test has its result" }
            val values = result.values.associateBy { it.parameterCode }
            return Test(
                name = test.version.name,
                method = test.version.method,
                sample = ReportFormat.tube(test.tube),
                sampleId = result.sampleId,
                collectedAt = ReportFormat.dateTime(result.collectedAt),
                receivedAt = ReportFormat.dateTime(result.receivedAt),
                testedAt = test.item.sentOutTo,
                earlier = test.earlier.map { ReportFormat.date(it.collectedAt) },
                lines =
                    test.version.parameters.mapNotNull { parameter ->
                        values[parameter.code]?.let { value ->
                            Line(
                                name = parameter.name,
                                value = value.reported,
                                unit = ReportFormat.unit(value.unit),
                                range = ReportFormat.range(value.rangeLow, value.rangeHigh, parameter.decimals),
                                flag = ReportFormat.flag(value.flag),
                                narrative = parameter.narrative,
                                earlier = if (parameter.narrative) emptyList() else test.earlier.map { earlierValue(it, value) },
                            )
                        }
                    },
            )
        }

        /** [current]'s parameter as [earlier] reported it, with its flag, if in the same unit; else empty. */
        private fun earlierValue(
            earlier: EarlierResult,
            current: ReportedValue,
        ): String =
            earlier.values
                .firstOrNull { it.parameterCode == current.parameterCode && it.unit == current.unit }
                ?.let { listOf(it.reported, ReportFormat.flag(it.flag)).filter(String::isNotEmpty).joinToString(" ") }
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
     * each signatory signs for (ADR-106).
     */
    GENERAL("general", 12),
}
