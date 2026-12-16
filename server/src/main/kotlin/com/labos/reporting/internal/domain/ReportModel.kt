package com.labos.reporting.internal.domain

import com.labos.platform.IST
import com.labos.platform.RegistrationDocument

/**
 * A report as its template shows it (implementation guide §10.2, ADR-046): built once, with every
 * value already formatted, so the template only loops and branches over it. It carries what plan
 * §3.5 requires a report to show that exists before signing; the signatory's block, the report
 * time and the verification QR code join it with signing.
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
) {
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
    )

    /** One parameter's value, as the report prints it. */
    data class Line(
        val name: String,
        val value: String,
        val unit: String,
        val range: String,
        /** `L` or `H` for a value outside its range, else empty. */
        val flag: String,
    ) {
        val outOfRange: Boolean get() = flag.isNotEmpty()
    }

    companion object {
        /** The model of [content], as a [preview] or, from signing on, as the report itself. */
        fun of(
            content: ReportContent,
            preview: Boolean,
        ): ReportModel {
            val visit = content.visit
            val validated = content.tests.filter { it.validated }
            val firstCollection = content.tests.mapNotNull { it.result?.collectedAt }.minOrNull()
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
                    ),
                tests = validated.map(::test),
                pending = content.tests.filterNot { it.validated }.map { it.version.name },
                preview = preview,
            )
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
                receivedAt = ReportFormat.dateTime(result.acceptedAt),
                lines =
                    test.version.parameters.mapNotNull { parameter ->
                        values[parameter.code]?.let { value ->
                            Line(
                                name = parameter.name,
                                value = value.reported,
                                unit = ReportFormat.unit(value.unit),
                                range = ReportFormat.range(value.rangeLow, value.rangeHigh, parameter.decimals),
                                flag = ReportFormat.flag(value.flag),
                            )
                        }
                    },
            )
        }
    }
}

/** A tested template a report is rendered with, at its version (implementation guide §10.2). */
enum class ReportTemplate(
    val id: String,
    val version: Int,
) {
    /** For every department, until each has its own (Phase 1, September). */
    GENERAL("general", 1),
}
