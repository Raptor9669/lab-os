package com.labos.reporting.internal.app

import com.labos.platform.Ids
import com.labos.platform.QrCodes
import com.labos.platform.SiteId
import com.labos.platform.StaffProfile
import com.labos.platform.TenantContext
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.domain.PresenceShown
import com.labos.reporting.internal.domain.ReportContent
import com.labos.reporting.internal.domain.ReportFormat
import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.domain.SignBatchItem
import com.labos.reporting.internal.domain.SigningCertificate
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
     * Each of [chosen], with its row version, signed by [profile] at [signingTime] with
     * [certificate], in order; with the evidence of [presence] at its site, if any.
     */
    fun prepare(
        chosen: List<Pair<ReportContent, Int>>,
        profile: StaffProfile,
        certificate: SigningCertificate,
        signingTime: Instant,
        presence: Map<SiteId, PresenceShown>,
    ): List<SignBatchItem> =
        Parallel.map(chosen.withIndex().toList(), rendering.concurrency) { (position, entry) ->
            val (content, version) = entry
            val versionId = ReportVersionId(Ids.new())
            val model = signedModel(content, profile, signingTime, versionId)
            val pdf = renderer.pdf(model)
            SignBatchItem(
                position = position,
                reportId = content.report.id,
                reportVersion = version,
                versionId = versionId,
                contentHash = contents.hash(content),
                document = pdf,
                toBeSigned = signer.prepare(pdf, certificate.chain, signingTime),
                presence = presence[content.report.siteId],
                model = mapper.writeValueAsString(model),
            )
        }

    private fun signedModel(
        content: ReportContent,
        profile: StaffProfile,
        signingTime: Instant,
        versionId: ReportVersionId,
    ): ReportModel {
        val registration = checkNotNull(profile.councilRegistration) { "The signatory engine requires a registration" }
        val verificationUrl = SignedVersions.verificationUrl(signing, VersionReference(TenantContext.current(), versionId))
        val signature =
            ReportModel.Signature(
                signatory = profile.registeredName,
                qualifications = profile.qualifications.map(ReportFormat::qualification).sorted().joinToString(", "),
                registration = ReportFormat.registration(registration),
                authorisedAt = ReportFormat.dateTime(signingTime),
                verificationUrl = verificationUrl,
                qrCode = "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(QrCodes.svg(verificationUrl).toByteArray()),
            )
        return ReportModel.of(content, preview = false, signature = signature)
    }
}
