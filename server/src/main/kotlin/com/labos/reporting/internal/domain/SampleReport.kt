package com.labos.reporting.internal.domain

/**
 * A made-up report that shows how the lab's settings print (ADR-155). Its patient, tests and values say what
 * they are, so it can't pass for a medical report, and SAMPLE is across every page.
 */
internal object SampleReport {
    fun of(
        lab: ReportModel.Lab,
        settings: ReportSettings,
        accreditation: ReportModel.Accreditation?,
        verificationUrl: String,
        qrCode: String,
    ): ReportModel =
        ReportModel(
            template = ReportTemplate.GENERAL,
            lab = lab,
            patient = ReportModel.Patient("Sample patient", "P-SAMPLE", "Age", "Sex", "V-SAMPLE", referredBy = "Sample doctor"),
            tests =
                listOf(
                    test(
                        "Sample test one",
                        "First department",
                        settings,
                        listOf(line("First value", "A value"), line("Second value", "A value")),
                    ),
                    test("Sample test two", "Second department", settings, listOf(line("Third value", "A value"))),
                ),
            pending = emptyList(),
            preview = false,
            signature =
                ReportModel.Signature(
                    signatory = "Name of the signatory",
                    qualifications = "Qualifications",
                    registration = "Medical council, Reg. No.",
                    authorisedAt = DATE_AND_TIME,
                    verificationUrl = verificationUrl,
                    qrCode = qrCode,
                ),
            departmentPages = settings.departments == DepartmentLayout.OWN_PAGE,
            accreditation = accreditation,
            outOfForce = "SAMPLE",
            appearance = ReportModel.Appearance.of(settings.appearance),
        )

    private fun test(
        name: String,
        department: String,
        settings: ReportSettings,
        lines: List<ReportModel.Line>,
    ) = ReportModel.Test(
        name = name,
        method = "Method",
        sample = "Type of sample (tube)",
        sampleId = "S-SAMPLE",
        collectedAt = DATE_AND_TIME,
        receivedAt = DATE_AND_TIME,
        lines = lines.map { it.copy(earlier = List(settings.earlierResults) { "Value" }) },
        earlier = List(settings.earlierResults) { "Date" },
        department = department.takeIf { settings.departments != DepartmentLayout.TOGETHER },
    )

    private fun line(
        name: String,
        value: String,
    ) = ReportModel.Line(name = name, value = value, unit = "Unit", range = "Low–high", flag = "")

    private const val DATE_AND_TIME = "Date and time"
}
