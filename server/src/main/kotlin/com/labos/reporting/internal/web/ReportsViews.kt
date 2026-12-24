package com.labos.reporting.internal.web

import com.labos.orders.VisitSummary
import com.labos.platform.PresenceRule
import com.labos.platform.RegistrationDocument
import com.labos.platform.StaffProfile
import com.labos.platform.atUtc
import com.labos.reporting.internal.app.CoSigningView
import com.labos.reporting.internal.app.ReportRow
import com.labos.reporting.internal.app.ReportView
import com.labos.reporting.internal.app.SignedVersion
import com.labos.reporting.internal.app.SigningReadiness
import com.labos.reporting.internal.domain.LineUnits
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportContent
import com.labos.reporting.internal.domain.ReportFormat
import com.labos.reporting.internal.domain.ReportStatus
import com.labos.reporting.internal.domain.ReportTest
import com.labos.reporting.internal.domain.SigningEligibility
import com.labos.reporting.internal.web.api.model.CoSignatory
import com.labos.reporting.internal.web.api.model.Department
import com.labos.reporting.internal.web.api.model.Flag
import com.labos.reporting.internal.web.api.model.MissingDetail
import com.labos.reporting.internal.web.api.model.PatientSex
import com.labos.reporting.internal.web.api.model.ReportAmendment
import com.labos.reporting.internal.web.api.model.ReportDetails
import com.labos.reporting.internal.web.api.model.ReportLab
import com.labos.reporting.internal.web.api.model.ReportPatient
import com.labos.reporting.internal.web.api.model.ReportRange
import com.labos.reporting.internal.web.api.model.ReportRegistration
import com.labos.reporting.internal.web.api.model.ReportSigning
import com.labos.reporting.internal.web.api.model.ReportSummary
import com.labos.reporting.internal.web.api.model.ReportValue
import com.labos.reporting.internal.web.api.model.SigningBlockReason
import com.labos.reporting.internal.web.api.model.SigningHelperCheck
import com.labos.reporting.internal.web.api.model.Tube
import org.springframework.core.convert.converter.Converter
import org.springframework.stereotype.Component
import java.util.HexFormat
import com.labos.reporting.internal.web.api.model.CoSignature as CoSignatureDto
import com.labos.reporting.internal.web.api.model.CoSigning as CoSigningDto
import com.labos.reporting.internal.web.api.model.ReportStatus as ReportStatusView
import com.labos.reporting.internal.web.api.model.ReportTest as ReportTestView
import com.labos.reporting.internal.web.api.model.ReportVersion as ReportVersionView
import com.labos.reporting.internal.web.api.model.ReportVersionStatus as ReportVersionStatusView
import com.labos.reporting.internal.web.api.model.SignatoryComment as SignatoryCommentView
import com.labos.reporting.internal.web.api.model.SigningBlock as SigningBlockView

internal fun ReportRow.toSummary(): ReportSummary = report.toSummary(visit, coSigning)

private fun Report.toSummary(
    visit: VisitSummary,
    coSigning: CoSigningView?,
): ReportSummary =
    ReportSummary(
        id = id.value,
        visitId = visitId.value,
        visitNumber = visit.number,
        siteId = siteId.value,
        patientName = visit.patientName,
        patientNumber = visit.patientNumber,
        urgent = visit.urgent.takeIf { it },
        status = status.toView(),
        testCount = progress.tests,
        validatedCount = progress.validated,
        flaggedCount = progress.flagged,
        updatedAt = updatedAt.atUtc(),
        readyAt = readyAt?.atUtc(),
        authorisedAt = authorisedAt?.atUtc(),
        amendment = amendment?.let { ReportAmendment(it.replaces, it.reason, it.startedAt.atUtc()) },
        interimVersion = interimVersion,
        coSigning = coSigning?.toView(),
    )

private fun CoSigningView.toView(): CoSigningDto =
    CoSigningDto(
        signatures =
            coSigning.signatures.map { signature ->
                CoSignatureDto(
                    name = signature.share.name,
                    departments = signature.share.departments.map { Department.forValue(it.code) },
                    signedAt = signature.signedAt?.atUtc(),
                )
            },
        mine = mine,
    )

internal fun ReportView.toDetails(): ReportDetails =
    content.toDetails(signing?.toView(readiness, interimEligible), versions, sensitive, restricted, coSigning)

/** A colleague a signatory may name to co-sign, as a report would print them (ADR-106). */
internal fun StaffProfile.toCoSignatory(): CoSignatory =
    CoSignatory(
        id = userId.value,
        name = registeredName,
        qualifications = qualifications.map(ReportFormat::qualification).sorted().joinToString(", "),
    )

/** [restricted]: a sensitive report whose results the staff member may not see, so its values are left out (ADR-079). */
private fun ReportContent.toDetails(
    signing: ReportSigning?,
    versions: List<SignedVersion>,
    sensitive: Boolean,
    restricted: Boolean,
    coSigning: CoSigningView?,
): ReportDetails {
    val summary = report.toSummary(visit, coSigning)
    val registration = rules.establishmentRegistration?.takeIf { rules.showsRegistrationOn(RegistrationDocument.REPORT) }
    return ReportDetails(
        id = summary.id,
        visitId = summary.visitId,
        visitNumber = summary.visitNumber,
        siteId = summary.siteId,
        patientName = summary.patientName,
        patientNumber = summary.patientNumber,
        status = summary.status,
        testCount = summary.testCount,
        validatedCount = summary.validatedCount,
        flaggedCount = summary.flaggedCount,
        updatedAt = summary.updatedAt,
        readyAt = summary.readyAt,
        authorisedAt = summary.authorisedAt,
        amendment = summary.amendment,
        interimVersion = summary.interimVersion,
        urgent = summary.urgent,
        coSigning = summary.coSigning,
        patient =
            ReportPatient(
                name = visit.patientName,
                number = visit.patientNumber,
                sex = PatientSex.forValue(visit.patientSex.code),
                birthDate = visit.patientBirthDate,
                birthDateApproximate = visit.patientBirthDateApproximate,
            ),
        lab =
            ReportLab(
                name = lab.displayName,
                legalName = lab.legalName,
                siteName = site.name,
                address = site.address,
                registration = registration?.let { ReportRegistration(label = it.label, number = site.registrationNumber) },
            ),
        tests = tests.map { it.toView(withheld = restricted) },
        missing = missing.map { MissingDetail.forValue(it.code) },
        sensitive = sensitive,
        restricted = restricted,
        signing = signing,
        versions = versions.map { it.toView() },
        comment =
            report.comment?.takeUnless { restricted }?.let {
                SignatoryCommentView(text = it.text, writtenAt = it.at.atUtc(), outdated = commentOutdated.takeIf { outdated -> outdated })
            },
    )
}

private fun SignedVersion.toView(): ReportVersionView =
    ReportVersionView(
        id = version.id.value,
        number = version.number,
        status = ReportVersionStatusView.forValue(version.status.code),
        signedBy = version.summary.signatories,
        signedAt = version.signedAt.atUtc(),
        sha256 = HexFormat.of().formatHex(version.sha256),
        verificationUrl = verificationUrl,
        amendmentReason = version.amendmentReason,
        interim = version.interim,
        letterheadCopy = letterheadCopy && version.voiding == null,
        markedCopy = markedCopy,
        voidReason = version.voiding?.reason,
        voidedAt = version.voiding?.at?.atUtc(),
    )

private fun SigningEligibility.toView(
    readiness: SigningReadiness?,
    interimEligible: Boolean,
): ReportSigning =
    ReportSigning(
        eligible = eligible,
        coSignatureFor = coSignatureFor.map { Department.forValue(it.code) },
        interimEligible = interimEligible,
        certificateRegistered = readiness?.certificateRegistered == true,
        helper =
            readiness?.helper?.let { helper ->
                SigningHelperCheck(
                    name = helper.name,
                    presenceRequired = helper.presenceRule == PresenceRule.ON_SITE,
                    presenceShown = helper.presence != null,
                    presenceVia = helper.presence?.agentName,
                )
            },
        blocks =
            blocks.map { block ->
                SigningBlockView(
                    reason = SigningBlockReason.forValue(block.reason.code),
                    testCode = block.testCode,
                    department = block.department?.let { Department.forValue(it.code) },
                )
            },
    )

private fun ReportTest.toView(withheld: Boolean): ReportTestView {
    val parameters = version.parameters.associateBy { it.code }
    val shown = result?.takeIf { it.validated && !withheld }
    return ReportTestView(
        orderItemId = item.id.value,
        testCode = item.testCode,
        name = version.name,
        method = version.method,
        tube = Tube.forValue(tube.code),
        sample = ReportFormat.sample(version.specimens, tube, version.timing),
        validated = validated,
        testResultId = result?.id?.value,
        sampleId = result?.sampleId,
        collectedAt = result?.collectedAt?.atUtc(),
        receivedAt = result?.receivedAt?.atUtc(),
        validatedAt = result?.validatedAt?.atUtc(),
        comment = version.reportComment,
        propertyValues =
            shown?.values.orEmpty().map { value ->
                val units = LineUnits.of(parameters[value.parameterCode], value)
                ReportValue(
                    parameterCode = value.parameterCode,
                    name = parameters[value.parameterCode]?.name ?: value.parameterCode,
                    value = units.value(value.reported),
                    unit = units.printed.ifEmpty { null },
                    flag = value.flag?.let { Flag.forValue(it.code) },
                    range =
                        if (value.rangeLow == null && value.rangeHigh == null) {
                            null
                        } else {
                            ReportRange(
                                low = value.rangeLow?.let(units::limit),
                                high = value.rangeHigh?.let(units::limit),
                            )
                        },
                )
            },
    )
}

private fun ReportStatus.toView(): ReportStatusView = ReportStatusView.forValue(code)

/** Reads the queue's status filter as the contract writes it. */
@Component
internal class ReportStatusConverter : Converter<String, ReportStatusView> {
    override fun convert(source: String): ReportStatusView = ReportStatusView.forValue(source)
}
