package com.labos.reporting.internal.web

import com.labos.platform.PatientPage
import com.labos.platform.PatientPages
import com.labos.platform.PublicPageKind
import com.labos.platform.RateLimit
import com.labos.platform.RateLimits
import com.labos.reporting.internal.app.SignedVersions
import com.labos.reporting.internal.app.VerifiedVersion
import com.labos.reporting.internal.app.VerifyReports
import com.labos.reporting.internal.domain.ReportFormat
import com.labos.reporting.internal.domain.VersionReference
import com.labos.reporting.internal.signing.SigningProperties
import jakarta.servlet.http.HttpServletRequest
import org.springframework.core.io.ClassPathResource
import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.ModelAndView
import java.time.Duration
import java.util.HexFormat

/** Report verification pages are public pages at `/r/<reference>` (ADR-048). */
@Component
internal class VerificationPages : PublicPageKind {
    override val prefix: String = PREFIX

    companion object {
        const val PREFIX = "r"
    }
}

/**
 * A signed report version's verification page, which its QR code opens (REQ-REPT-009, guide §10.6):
 * the lab, when it was authorised, the patient's initials with age and sex, the tests, the
 * signatory and whether it is still the current version. Anyone holding the report may open it, with
 * no sign-in. A file dropped on the page is hashed in the browser and compared, never uploaded.
 * Requests are rate-limited by the address they come from.
 */
@Controller
@PatientPage
@RequestMapping("/${VerificationPages.PREFIX}")
internal class VerificationPageController(
    private val verify: VerifyReports,
    private val pages: PatientPages,
    private val limits: RateLimits,
    private val properties: SigningProperties,
) {
    /** Any [reference] is answered with a page: one mistyped or cut short matches no report, like one never given. */
    @GetMapping("/{reference}")
    fun show(
        @PathVariable reference: String,
        @RequestParam(required = false) lang: String?,
        request: HttpServletRequest,
    ): ModelAndView {
        limits.take(PAGES, pages.clientAddress(request))
        val language = lang?.takeIf { it in LANGUAGES } ?: request.locale.language.takeIf { it in LANGUAGES } ?: LANGUAGES.first()
        pages.showIn(request, language)
        val found = VersionReference.parse(reference)?.let(verify::find)
        return if (found == null) {
            ModelAndView(VIEW, mapOf("page" to VerificationPageView.notFound(reference, language)), HttpStatus.NOT_FOUND)
        } else {
            ModelAndView(VIEW, mapOf("page" to view(reference, found, language)))
        }
    }

    /** The script that hashes a dropped file in the browser. */
    @GetMapping("/verify.js", produces = ["text/javascript"])
    fun script(): ResponseEntity<Resource> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.maxAge(SCRIPT_LIFETIME).cachePublic())
            .contentType(MediaType.parseMediaType("text/javascript"))
            .body(ClassPathResource(SCRIPT))

    private fun view(
        reference: String,
        found: VerifiedVersion,
        language: String,
    ): VerificationPageView {
        val summary = found.version.summary
        return VerificationPageView(
            reference = reference,
            language = language,
            found = true,
            status = found.status.code,
            caution = found.status.caution,
            labName = summary.labName,
            siteName = summary.siteName,
            authorisedAt = ReportFormat.dateTime(found.version.signedAt),
            patient = listOf(summary.patientInitials, summary.patientAge, summary.patientSex).filter { it.isNotEmpty() }.joinToString(", "),
            tests = summary.testNames,
            signatory = summary.signatories,
            sha256 = HexFormat.of().formatHex(found.version.sha256),
            current = found.current?.let { SignedVersions.verificationUrl(properties, it) },
        )
    }

    private companion object {
        const val VIEW = "reporting/verification"
        const val SCRIPT = "reporting/patient-pages/verify.js"
        val LANGUAGES = listOf("en", "hi")
        val SCRIPT_LIFETIME: Duration = Duration.ofHours(1)

        /** Generous, since a lab's patients may share one network's address. */
        val PAGES = RateLimit("reporting.verification.pages", tries = 120, per = Duration.ofMinutes(1))
    }
}

/** A verification page, every value formatted already (ADR-013). */
internal data class VerificationPageView(
    val reference: String,
    val language: String,
    val found: Boolean,
    val status: String? = null,
    /** Whether the status warns against relying on the version: it is being corrected, or was replaced. */
    val caution: Boolean = false,
    val labName: String? = null,
    val siteName: String? = null,
    val authorisedAt: String? = null,
    val patient: String? = null,
    val tests: List<String> = emptyList(),
    val signatory: String? = null,
    /** The signed PDF's SHA-256, in hex, which a dropped file must match. */
    val sha256: String? = null,
    /** The current version's page, when a later version replaced this one. */
    val current: String? = null,
) {
    val otherLanguage: String get() = if (language == "hi") "en" else "hi"

    override fun toString(): String = "VerificationPageView(found=$found, status=$status)"

    companion object {
        fun notFound(
            reference: String,
            language: String,
        ) = VerificationPageView(reference, language, found = false)
    }
}
