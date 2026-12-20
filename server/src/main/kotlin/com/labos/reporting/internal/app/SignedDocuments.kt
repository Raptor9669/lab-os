package com.labos.reporting.internal.app

import com.labos.platform.Department
import com.labos.platform.Ids
import com.labos.platform.QrCodes
import com.labos.platform.SiteId
import com.labos.platform.StaffProfile
import com.labos.platform.TenantContext
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.domain.CoSigning
import com.labos.reporting.internal.domain.PresenceShown
import com.labos.reporting.internal.domain.ReportContent
import com.labos.reporting.internal.domain.ReportFormat
import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.domain.SignBatchItem
import com.labos.reporting.internal.domain.SigningCertificate
import com.labos.reporting.internal.domain.SigningPlan
import com.labos.reporting.internal.domain.VersionReference
import com.labos.reporting.internal.render.RendererProperties
import com.labos.reporting.internal.render.ReportRenderer
import com.labos.reporting.internal.signing.PadesSigner
import com.labos.reporting.internal.signing.SigningProperties
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.util.Base64

/**
 * The documents a batch asks a token to sign (implementation guide §10.4): each report rendered as
 * it will be signed, its signatory's block and QR code in place and its signing time fixed, with
 * what PAdES signs of it. Rendering is most of a batch's time, so reports are rendered a few at a
 * time, as many as the renderer takes at once (plan §6.6: 100 reports in under 2 minutes).
 */
@Component
internal class SignedDocuments(
    private val contents: ReportContents,
    private val renderer: ReportRenderer,
    private val signer: PadesSigner,
    private val signing: SigningProperties,
    private val rendering: RendererProperties,
    private val mapper: JsonMapper,
) {
    /**
     * Each of [chosen], signed by [profile] at [signingTime] with [certificate], in order; with the
     * evidence of [presence] at its site, if any. A report signed afresh is rendered with every
     * signatory's block; one whose co-signing continues is the PDF the earlier signatures are in.
     */
    fun prepare(
        chosen: List<ChosenReport>,
        certificate: SigningCertificate,
        signingTime: Instant,
        presence: Map<SiteId, PresenceShown>,
    ): List<SignBatchItem> =
        Parallel.map(chosen.withIndex().toList(), rendering.concurrency) { (position, entry) ->
            val site = entry.content.report.siteId
            when (entry) {
                is ChosenReport.Afresh -> afresh(position, entry, certificate, signingTime, presence[site])
                is ChosenReport.CoSigned -> continued(position, entry, certificate, signingTime, presence[site])
            }
        }

    private fun afresh(
        position: Int,
        chosen: ChosenReport.Afresh,
        certificate: SigningCertificate,
        signingTime: Instant,
        presence: PresenceShown?,
    ): SignBatchItem {
        val content = chosen.content
        val versionId = ReportVersionId(Ids.new())
        val model = signedModel(content, chosen.plan, signingTime, versionId)
        val pdf = renderer.pdf(model)
        return SignBatchItem(
            position = position,
            reportId = content.report.id,
            reportVersion = chosen.reportVersion,
            versionId = versionId,
            contentHash = contents.hash(content),
            document = pdf,
            toBeSigned = signer.prepare(pdf, certificate.chain, signingTime),
            presence = presence,
            model = mapper.writeValueAsString(model),
            shares = chosen.plan.shares.takeIf { chosen.plan.coSigned },
        )
    }

    /** The next signature of [chosen]'s co-signing: PAdES adds it to the PDF as it stands, the earlier ones untouched (ADR-106). */
    private fun continued(
        position: Int,
        chosen: ChosenReport.CoSigned,
        certificate: SigningCertificate,
        signingTime: Instant,
        presence: PresenceShown?,
    ): SignBatchItem {
        val coSigning = chosen.coSigning
        val document = checkNotNull(coSigning.document) { "An open co-signing keeps its document" }
        return SignBatchItem(
            position = position,
            reportId = coSigning.reportId,
            reportVersion = chosen.reportVersion,
            versionId = coSigning.versionId,
            contentHash = coSigning.contentHash,
            document = document,
            toBeSigned = signer.prepare(document, certificate.chain, signingTime),
            presence = presence,
            coSigningId = coSigning.id,
        )
    }

    private fun signedModel(
        content: ReportContent,
        plan: SigningPlan,
        signingTime: Instant,
        versionId: ReportVersionId,
    ): ReportModel {
        val profile = plan.lead
        val verificationUrl = SignedVersions.verificationUrl(signing, VersionReference(TenantContext.current(), versionId))
        val signature =
            ReportModel.Signature(
                signatory = profile.registeredName,
                qualifications = qualifications(profile),
                registration = registration(profile),
                authorisedAt = ReportFormat.dateTime(signingTime),
                departments = departments(plan.leadDepartments).takeIf { plan.coSigned },
                verificationUrl = verificationUrl,
                qrCode = "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(QrCodes.svg(verificationUrl).toByteArray()),
            )
        val coSignatories =
            plan.coSignatories.map { (colleague, theirs) ->
                ReportModel.CoSignatory(colleague.registeredName, qualifications(colleague), registration(colleague), departments(theirs))
            }
        return ReportModel.of(content, preview = false, signature = signature, coSignatories = coSignatories)
    }

    private fun qualifications(profile: StaffProfile): String =
        profile.qualifications.map(ReportFormat::qualification).sorted().joinToString(", ")

    private fun registration(profile: StaffProfile): String =
        ReportFormat.registration(checkNotNull(profile.councilRegistration) { "The signatory engine requires a registration" })

    /** [departments] as a signatory's block names them, in the catalogue's order. */
    private fun departments(
        departments: Set<Department>,
    ): String = departments.sortedBy { it.ordinal }.joinToString(", ", transform = ReportFormat::department)
}

/** A report a signatory chose to sign, as the signatory engine let them: its content, and its row version then. */
internal sealed interface ChosenReport {
    val content: ReportContent
    val reportVersion: Int

    /** Signed from the start, by [plan]'s signatories: the signatory alone, or with those who co-sign (ADR-106). */
    data class Afresh(
        override val content: ReportContent,
        override val reportVersion: Int,
        val plan: SigningPlan,
    ) : ChosenReport

    /** The next signature of a [coSigning] the signatory was named in (ADR-106). */
    data class CoSigned(
        override val content: ReportContent,
        override val reportVersion: Int,
        val coSigning: CoSigning,
    ) : ChosenReport
}
