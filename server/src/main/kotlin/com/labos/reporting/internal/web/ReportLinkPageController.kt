package com.labos.reporting.internal.web

import com.labos.integration.MessageChannel
import com.labos.platform.ApplicationProblem
import com.labos.platform.EmailAddresses
import com.labos.platform.OneTimeCode
import com.labos.platform.PatientLinkToken
import com.labos.platform.PatientPage
import com.labos.platform.PatientPages
import com.labos.platform.PermissionDenied
import com.labos.platform.Purpose
import com.labos.platform.RateLimit
import com.labos.platform.RateLimits
import com.labos.platform.Requires
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.app.DeliverReports
import com.labos.reporting.internal.app.LinkPage
import com.labos.reporting.internal.app.OpenReportLink
import com.labos.reporting.internal.app.OpenedLink
import com.labos.reporting.internal.app.ReportLinks
import com.labos.reporting.internal.domain.LinkCodeSpent
import com.labos.reporting.internal.domain.Openings
import com.labos.reporting.internal.domain.PatientResults
import com.labos.reporting.internal.domain.ReportFormat
import com.labos.reporting.internal.domain.ReportLinkBeingCorrected
import com.labos.reporting.internal.domain.ReportLinkLocked
import com.labos.reporting.internal.domain.ReportLinkNotOpened
import com.labos.reporting.internal.domain.TooManyLinkCodes
import com.labos.reporting.internal.domain.WrongBirthDate
import com.labos.reporting.internal.domain.WrongLinkCode
import jakarta.servlet.http.HttpServletRequest
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.servlet.ModelAndView
import org.springframework.web.servlet.view.RedirectView
import org.springframework.web.util.UriComponentsBuilder
import java.time.DateTimeException
import java.time.Duration
import java.time.LocalDate
import java.util.Optional
import java.util.UUID

/**
 * What the patient sent with the page's forms, or carries in its address after a code was sent.
 * Every value is text as it arrived, so a malformed one is an error on the page, never a failure.
 */
internal data class LinkForm(
    val lang: String? = null,
    /** The code sent, by its ID. */
    val sent: String? = null,
    val code: String? = null,
    val day: String? = null,
    val month: String? = null,
    val year: String? = null,
    val opening: String? = null,
) {
    val sentId: UUID? get() = sent?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    val birthDate: LocalDate?
        get() {
            val (d, m, y) = listOf(day, month, year).map { it?.trim()?.toIntOrNull() ?: return null }
            return try {
                LocalDate.of(y, m, d).takeIf { y >= MIN_YEAR }
            } catch (_: DateTimeException) {
                null
            }
        }

    val validOpening: String? get() = opening?.takeIf { Openings.FORMAT.matches(it) }

    override fun toString(): String = "LinkForm(lang=$lang)"

    private companion object {
        const val MIN_YEAR = 1900
    }
}

/**
 * The page a report's link opens, on the patient's own phone (REQ-REPT-013, implementation guide
 * §10.6, ADR-050), rendered on the server and usable without JavaScript. The patient enters their
 * date of birth, or asks for a code and enters it; the report's summary then shows, with its signed
 * PDF to download. A passed check is carried in the page's forms only, since patient pages set no
 * cookie (ADR-031), so reloading the report asks to send the form again.
 *
 * Every request runs as the patient the link names (`PatientLinkFilter`), and is rate-limited by the
 * address it comes from, on top of the limits on codes and tries per link.
 */
@Controller
@PatientPage
@RequestMapping("/${ReportLinks.PREFIX}/{token}")
internal class ReportLinkPageController(
    private val links: OpenReportLink,
    private val pages: PatientPages,
    private val limits: RateLimits,
) {
    @GetMapping
    @Requires(ReportingPermissions.OPEN_LINK, Purpose.CARE)
    fun show(
        @PathVariable token: String,
        form: LinkForm,
        request: HttpServletRequest,
    ): ModelAndView {
        limits.take(PAGES, pages.clientAddress(request))
        return render(token, links.open(linkToken(token), form.sentId), form, request)
    }

    @PostMapping("/birth-date")
    @Requires(ReportingPermissions.OPEN_LINK, Purpose.CARE)
    fun checkBirthDate(
        @PathVariable token: String,
        form: LinkForm,
        request: HttpServletRequest,
    ): ModelAndView {
        val address = pages.clientAddress(request)
        limits.take(PAGES, address)
        val link = linkToken(token)
        val birthDate =
            form.birthDate
                ?: return render(token, links.open(link, null), form, request, PageError("day", "error.birth-date"), HttpStatus.BAD_REQUEST)
        limits.take(CHECKS, address)
        return try {
            opened(token, links.checkBirthDate(link, birthDate), form, request)
        } catch (problem: ApplicationProblem) {
            refused(problem, token, form, request)
        }
    }

    @PostMapping("/code")
    @Requires(ReportingPermissions.OPEN_LINK, Purpose.CARE)
    fun sendCode(
        @PathVariable token: String,
        form: LinkForm,
        request: HttpServletRequest,
    ): ModelAndView {
        val address = pages.clientAddress(request)
        limits.take(PAGES, address)
        limits.take(CODES, address)
        val link = linkToken(token)
        limits.take(CODES_PER_LINK, link.hash)
        val language = languageFor(links.open(link, null), form)
        return try {
            val sent = links.sendCode(link, language)
            redirect(pageLink(token, language, sent.id) + "#code")
        } catch (problem: ApplicationProblem) {
            refused(problem, token, form, request)
        }
    }

    @PostMapping("/open")
    @Requires(ReportingPermissions.OPEN_LINK, Purpose.CARE)
    fun checkCode(
        @PathVariable token: String,
        form: LinkForm,
        request: HttpServletRequest,
    ): ModelAndView {
        val address = pages.clientAddress(request)
        limits.take(PAGES, address)
        val link = linkToken(token)
        val sentId = form.sentId ?: return redirect(pageLink(token, form.lang, null))
        val code = form.code.orEmpty().filterNot(Char::isWhitespace)
        if (!OneTimeCode.FORMAT.matches(code)) {
            return render(token, links.open(link, sentId), form, request, PageError("code", "error.code"), HttpStatus.BAD_REQUEST)
        }
        limits.take(CHECKS, address)
        return try {
            opened(token, links.checkCode(link, sentId, code), form, request)
        } catch (problem: ApplicationProblem) {
            refused(problem, token, form, request)
        }
    }

    /** The report again, in another language, while the opening lasts. */
    @PostMapping("/report")
    @Requires(ReportingPermissions.OPEN_LINK, Purpose.CARE)
    fun report(
        @PathVariable token: String,
        form: LinkForm,
        request: HttpServletRequest,
    ): ModelAndView {
        limits.take(PAGES, pages.clientAddress(request))
        val link = linkToken(token)
        val opening = form.validOpening ?: return expired(token, form, request)
        return try {
            render(token, links.report(link, opening), form, request, opening = opening)
        } catch (_: ReportLinkNotOpened) {
            expired(token, form, request)
        }
    }

    @PostMapping("/report.pdf")
    @Requires(ReportingPermissions.OPEN_LINK, Purpose.CARE)
    fun pdf(
        @PathVariable token: String,
        form: LinkForm,
        request: HttpServletRequest,
    ): Any {
        limits.take(PAGES, pages.clientAddress(request))
        val link = linkToken(token)
        val opening = form.validOpening ?: return expired(token, form, request)
        return try {
            download(links.pdf(link, opening))
        } catch (_: ReportLinkNotOpened) {
            expired(token, form, request)
        } catch (_: ReportLinkBeingCorrected) {
            render(token, links.report(link, opening), form, request, status = HttpStatus.CONFLICT, opening = opening)
        }
    }

    private fun download(pdf: ByteArray): ResponseEntity<Resource> =
        ResponseEntity
            .ok()
            .contentType(MediaType.APPLICATION_PDF)
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("report.pdf").build().toString())
            .body(ByteArrayResource(pdf))

    private fun opened(
        token: String,
        opened: OpenedLink,
        form: LinkForm,
        request: HttpServletRequest,
    ): ModelAndView = render(token, opened.page, form, request, opening = opened.opening)

    /** The check again, saying the report closed after its few minutes. */
    private fun expired(
        token: String,
        form: LinkForm,
        request: HttpServletRequest,
    ): ModelAndView =
        render(
            token,
            links.open(linkToken(token), null),
            form,
            request,
            alert = "error.opening-expired",
            status = HttpStatus.UNPROCESSABLE_CONTENT,
        )

    /** What the page shows when a check or a code was refused; anything unforeseen is the patient pages' failure page. */
    private fun refused(
        problem: ApplicationProblem,
        token: String,
        form: LinkForm,
        request: HttpServletRequest,
    ): ModelAndView {
        val link = linkToken(token)
        return when (problem) {
            is WrongBirthDate -> {
                render(
                    token,
                    links.open(link, null),
                    form,
                    request,
                    PageError("day", "error.birth-date-wrong"),
                    BAD_REQUEST,
                )
            }

            is WrongLinkCode -> {
                render(
                    token,
                    links.open(link, form.sentId),
                    form,
                    request,
                    PageError("code", "error.code-wrong"),
                    BAD_REQUEST,
                )
            }

            is ReportLinkLocked -> {
                render(token, links.open(link, null), form, request, status = UNPROCESSABLE)
            }

            is LinkCodeSpent -> {
                render(token, links.open(link, null), form, request, alert = "error.code-spent", status = UNPROCESSABLE)
            }

            is TooManyLinkCodes -> {
                render(
                    token,
                    links.open(link, null),
                    form,
                    request,
                    alert = "error.too-many-codes",
                    status = UNPROCESSABLE,
                )
            }

            else -> {
                throw problem
            }
        }
    }

    @Suppress("LongParameterList")
    private fun render(
        token: String,
        page: LinkPage,
        form: LinkForm,
        request: HttpServletRequest,
        error: PageError? = null,
        status: HttpStatus = HttpStatus.OK,
        alert: String? = null,
        opening: String? = null,
    ): ModelAndView {
        val language = languageFor(page, form)
        pages.showIn(request, language)
        val view = ReportLinkPageView.of(token, page, language, form, error, alert, opening)
        return ModelAndView(VIEW, mapOf("page" to view), status)
    }

    private fun languageFor(
        page: LinkPage,
        form: LinkForm,
    ): String = form.lang?.takeIf { it in DeliverReports.LANGUAGES } ?: page.delivery.language

    /** The filter let the request through only for a well-formed token; anything else never gets here. */
    private fun linkToken(token: String): PatientLinkToken =
        PatientLinkToken.parse(token) ?: throw PermissionDenied(ReportingPermissions.OPEN_LINK)

    private fun redirect(path: String): ModelAndView =
        ModelAndView(
            RedirectView(path, true).apply {
                setStatusCode(HttpStatus.SEE_OTHER)
                setExposeModelAttributes(false)
            },
        )

    private companion object {
        const val VIEW = "reporting/report-link"
        val BAD_REQUEST = HttpStatus.BAD_REQUEST
        val UNPROCESSABLE = HttpStatus.UNPROCESSABLE_CONTENT

        /** Opening and reloading the page: generous, since patients behind one network share an address. */
        val PAGES = RateLimit("reporting.report-link.pages", tries = 120, per = Duration.ofMinutes(1))
        val CHECKS = RateLimit("reporting.report-link.checks", tries = 20, per = Duration.ofMinutes(10))
        val CODES = RateLimit("reporting.report-link.codes", tries = 10, per = Duration.ofMinutes(10))
        val CODES_PER_LINK = RateLimit("reporting.report-link.codes-per-link", tries = 5, per = Duration.ofMinutes(10))

        fun pageLink(
            token: String,
            language: String?,
            sent: UUID?,
        ): String =
            UriComponentsBuilder
                .fromPath("/${ReportLinks.PREFIX}/$token")
                .queryParamIfPresent("lang", Optional.ofNullable(language))
                .queryParamIfPresent("sent", Optional.ofNullable(sent))
                .build()
                .toUriString()
    }
}

/** A problem with what the patient sent: the field it is about, as the page's element ID, and its message key. */
internal data class PageError(
    val field: String,
    val message: String,
)

/** The report link's page, every value formatted already (ADR-013). */
internal data class ReportLinkPageView(
    val language: String,
    val otherLanguage: String,
    /** The page's own address, with the language, for the language link. */
    val path: String,
    val otherLanguageHref: String,
    val labName: String,
    val initials: String,
    /** Whether it is the doctor's copy, which speaks to the doctor of their patient's report (ADR-080). */
    val forDoctor: Boolean,
    /** check, locked, closed, correcting or report. */
    val state: String,
    /** birth-date or code. */
    val check: String,
    val error: PageError?,
    val alert: String?,
    val form: LinkForm,
    /** The code sent, while it can open the link. */
    val sentId: UUID?,
    /** Where the code goes: the number's last four digits, or the email address shown in part. */
    val sentTo: String,
    val channel: String,
    val codeUntil: String?,
    val linkExpires: String,
    val report: ReportSummaryView?,
) {
    fun errorFor(field: String): String? = error?.takeIf { it.field == field }?.message

    override fun toString(): String = "ReportLinkPageView(state=$state, check=$check)"

    data class ReportSummaryView(
        val opening: String,
        val openUntil: String,
        val siteName: String,
        val authorisedAt: String,
        val patient: String,
        val tests: List<String>,
        val signatory: String,
        val versionNumber: Int,
        /** Why the report was amended, when this version is an amendment (ADR-073). */
        val amendmentReason: String?,
        /** The results to read on the page, when the lab shows them (ADR-158). */
        val results: PatientResults?,
    )

    companion object {
        @Suppress("LongParameterList")
        fun of(
            token: String,
            page: LinkPage,
            language: String,
            form: LinkForm,
            error: PageError?,
            alert: String?,
            opening: String?,
        ): ReportLinkPageView {
            val summary = page.version.summary
            val other = if (language == "hi") "en" else "hi"
            val delivery = page.delivery
            val state =
                when {
                    opening != null && page.beingCorrected -> "correcting"
                    opening != null -> "report"
                    page.locked && delivery.closed -> "closed"
                    page.locked -> "locked"
                    else -> "check"
                }
            return ReportLinkPageView(
                language = language,
                otherLanguage = other,
                path = "/${ReportLinks.PREFIX}/$token",
                otherLanguageHref = "/${ReportLinks.PREFIX}/$token?lang=$other",
                labName = summary.labName,
                initials = summary.patientInitials,
                forDoctor = delivery.toDoctor,
                state = state,
                check = page.check.code,
                error = error,
                alert = alert,
                form = form,
                sentId = page.code?.id,
                sentTo =
                    if (delivery.channel == MessageChannel.EMAIL) {
                        EmailAddresses.masked(delivery.recipient)
                    } else {
                        delivery.recipient.takeLast(LAST_DIGITS)
                    },
                channel = delivery.channel.code,
                codeUntil = page.code?.let { ReportFormat.time(it.expiresAt) },
                linkExpires = ReportFormat.date(delivery.expiresAt.minusSeconds(1)),
                report =
                    opening?.takeIf { state == "report" }?.let {
                        ReportSummaryView(
                            opening = it,
                            openUntil = ReportFormat.time(checkNotNull(delivery.opening) { "An opened link has its opening" }.expiresAt),
                            siteName = summary.siteName,
                            authorisedAt = ReportFormat.dateTime(page.version.signedAt),
                            patient =
                                listOf(summary.patientInitials, summary.patientAge, summary.patientSex)
                                    .filter(String::isNotEmpty)
                                    .joinToString(", "),
                            tests = summary.testNames,
                            signatory = summary.signatories,
                            versionNumber = page.version.number,
                            amendmentReason = page.version.amendmentReason,
                            results = page.results,
                        )
                    },
            )
        }

        private const val LAST_DIGITS = 4
    }
}
