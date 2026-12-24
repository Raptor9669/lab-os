package com.labos.consent.internal.web

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.app.AnswerInvitation
import com.labos.consent.internal.app.ConsentChoices
import com.labos.consent.internal.app.InvitationLinks
import com.labos.consent.internal.app.InvitationPage
import com.labos.consent.internal.domain.CodeExpired
import com.labos.consent.internal.domain.CodeLocked
import com.labos.consent.internal.domain.CodeUsed
import com.labos.consent.internal.domain.Guardian
import com.labos.consent.internal.domain.GuardianNumberNeeded
import com.labos.consent.internal.domain.InvitationClosed
import com.labos.consent.internal.domain.MobileNotOnRecord
import com.labos.consent.internal.domain.NoticeVersionSuperseded
import com.labos.consent.internal.domain.TooManyCodes
import com.labos.consent.internal.domain.WrongCode
import com.labos.platform.ApplicationProblem
import com.labos.platform.OneTimeCode
import com.labos.platform.PatientLinkToken
import com.labos.platform.PatientPage
import com.labos.platform.PatientPages
import com.labos.platform.PermissionDenied
import com.labos.platform.Purpose
import com.labos.platform.RateLimit
import com.labos.platform.RateLimits
import com.labos.platform.Requires
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.servlet.ModelAndView
import java.time.Duration

/**
 * The page a patient opens from the desk's invitation, on their own phone (REQ-CONS-004,
 * ADR-031), rendered on the server and usable without JavaScript. One form holds the whole page:
 * the patient ticks purposes, sends themselves a code, and records their choices with it. After
 * each step the page reloads at its own address, which keeps their place, so reloading never
 * sends anything twice.
 *
 * Every request runs as the patient the link names (`PatientLinkFilter`), and is rate-limited by
 * the address it comes from, on top of the limits on codes per patient and per check.
 */
@Controller
@PatientPage
@RequestMapping("/${InvitationLinks.PREFIX}/{token}")
internal class InvitationPageController(
    private val answers: AnswerInvitation,
    private val pages: PatientPages,
    private val limits: RateLimits,
) {
    @GetMapping
    @Requires(ConsentPermissions.ANSWER_INVITATION, Purpose.STATUTORY)
    fun show(
        @PathVariable token: String,
        form: AnswerForm,
        request: HttpServletRequest,
    ): ModelAndView {
        limits.take(PAGES, pages.clientAddress(request))
        return render(Step(token, answers.open(linkToken(token), form.checkId), form, request))
    }

    @PostMapping("/code")
    @Requires(ConsentPermissions.ANSWER_INVITATION, Purpose.STATUTORY)
    fun sendCode(
        @PathVariable token: String,
        form: AnswerForm,
        request: HttpServletRequest,
    ): ModelAndView {
        val address = pages.clientAddress(request)
        limits.take(PAGES, address)
        val link = linkToken(token)
        val page = answers.open(link, null)
        val mobile = form.mobileIndex
        val channel = form.channel
        if (mobile == null || channel == null) {
            val errors =
                listOfNotNull(
                    PageError(page.firstMobileId, "error.mobile").takeIf { mobile == null },
                    PageError("via-sms", "error.channel").takeIf { channel == null },
                )
            return render(Step(token, page, form, request), errors = errors, status = BAD_REQUEST)
        }
        limits.take(CODES, address)
        limits.take(CODES_PER_LINK, link.hash)
        val language = languageFor(page, form, request)
        return try {
            val check = answers.sendCode(link, mobile, channel, language)
            redirect(InvitationPageViews(token).pageLink(form.copy(lang = language), check.id) + "#confirm")
        } catch (problem: ApplicationProblem) {
            codeRefused(problem, Step(token, page, form, request))
        }
    }

    /** Checks the code in a transaction of its own, so a wrong one counts, then records the choices. */
    @PostMapping
    @Requires(ConsentPermissions.ANSWER_INVITATION, Purpose.STATUTORY)
    fun record(
        @PathVariable token: String,
        form: AnswerForm,
        request: HttpServletRequest,
    ): ModelAndView {
        val address = pages.clientAddress(request)
        limits.take(PAGES, address)
        val link = linkToken(token)
        val page = answers.open(link, form.checkId)
        // No code the page can confirm with, such as one already used: back to the page, with the ticks kept.
        val check = page.check ?: return redirect(InvitationPageViews(token).pageLink(form, checkId = null))
        val checkId = check.id
        val step = Step(token, page, form, request)
        val code = form.code.orEmpty().filterNot(Char::isWhitespace)
        val guardian = form.guardianName
        val errors =
            listOfNotNull(
                PageError(GUARDIAN, "error.guardian-name").takeIf { page.child && guardian == null },
                PageError(GUARDIAN, "error.guardian-name-size").takeIf { guardian.orEmpty().length > Guardian.MAX_NAME },
                PageError("code", "error.code").takeUnless { OneTimeCode.FORMAT.matches(code) },
            )
        if (errors.isNotEmpty()) return render(step, errors = errors, status = BAD_REQUEST)
        limits.take(CODE_CHECKS, address)
        val language = languageFor(step.page, form, request)
        val choices = ConsentChoices(form.noticeVersion ?: 0, language, form.purposes, checkId, code, guardian)
        return try {
            answers.checkCode(link, checkId, code)
            answers.capture(link, choices)
            redirect(InvitationPageViews(token).pageLink(AnswerForm(lang = language), checkId = null))
        } catch (problem: ApplicationProblem) {
            recordRefused(problem, step) { answers.open(link, checkId) }
        }
    }

    /** What the page shows when no code could be sent; anything unforeseen is the patient pages' failure page. */
    private fun codeRefused(
        problem: ApplicationProblem,
        step: Step,
    ): ModelAndView =
        when (problem) {
            is TooManyCodes -> render(step, alert = PageAlert("error.too-many-codes"), status = UNPROCESSABLE)
            is MobileNotOnRecord -> mobileRefused(step, "error.mobile-changed")
            is GuardianNumberNeeded -> mobileRefused(step, "error.guardian-number")
            is InvitationClosed -> redirect(InvitationPageViews(step.token).pagePath)
            else -> throw problem
        }

    private fun mobileRefused(
        step: Step,
        message: String,
    ): ModelAndView = render(step, errors = listOf(PageError(step.page.firstMobileId, message)), status = UNPROCESSABLE)

    /**
     * What the page shows when the choices weren't recorded. A code that can't confirm anything any
     * more is dropped, so the page offers a new one; a newer notice is shown, which the same code
     * still confirms choices on.
     */
    private fun recordRefused(
        problem: ApplicationProblem,
        step: Step,
        reopen: () -> InvitationPage,
    ): ModelAndView =
        when (problem) {
            is WrongCode -> render(step, errors = listOf(PageError("code", "error.code-wrong")), status = BAD_REQUEST)
            is CodeLocked -> render(step.withoutCode(), alert = PageAlert("error.code-locked"), status = UNPROCESSABLE)
            is CodeExpired -> render(step.withoutCode(), alert = PageAlert("error.code-expired"), status = UNPROCESSABLE)
            is CodeUsed -> render(step.withoutCode(), alert = PageAlert("error.code-used"), status = UNPROCESSABLE)
            is GuardianNumberNeeded -> mobileRefused(step.withoutCode(), "error.guardian-number")
            is NoticeVersionSuperseded -> render(step.copy(page = reopen()), alert = PageAlert("error.notice-updated"), status = CONFLICT)
            is InvitationClosed -> redirect(InvitationPageViews(step.token).pagePath)
            else -> throw problem
        }

    /** The page as the patient left it at one step. */
    private data class Step(
        val token: String,
        val page: InvitationPage,
        val form: AnswerForm,
        val request: HttpServletRequest,
    ) {
        fun withoutCode(): Step = copy(page = page.copy(check = null))
    }

    private fun render(
        step: Step,
        errors: List<PageError> = emptyList(),
        alert: PageAlert? = null,
        status: HttpStatus = HttpStatus.OK,
    ): ModelAndView {
        val language = languageFor(step.page, step.form, step.request)
        pages.showIn(step.request, language)
        val view = InvitationPageViews(step.token).view(step.page, language, step.form, errors, alert)
        return ModelAndView(VIEW, mapOf("page" to view), status)
    }

    private fun languageFor(
        page: InvitationPage,
        form: AnswerForm,
        request: HttpServletRequest,
    ): String = ConsentPages.languageFor(page.notice.languages, form.lang, request)

    /** The filter let the request through only for a well-formed token; anything else never gets here. */
    private fun linkToken(token: String): PatientLinkToken =
        PatientLinkToken.parse(token) ?: throw PermissionDenied(ConsentPermissions.ANSWER_INVITATION)

    private fun redirect(path: String): ModelAndView = ConsentPages.redirect(path)

    private companion object {
        const val VIEW = "consent/invitation"
        const val GUARDIAN = "guardian"
        val BAD_REQUEST = HttpStatus.BAD_REQUEST
        val UNPROCESSABLE = HttpStatus.UNPROCESSABLE_CONTENT
        val CONFLICT = HttpStatus.CONFLICT

        /** Opening and reloading the page: generous, since patients behind one network share an address. */
        val PAGES = RateLimit("consent.invitation.pages", tries = 120, per = Duration.ofMinutes(1))
        val CODES = RateLimit("consent.invitation.codes", tries = 10, per = Duration.ofMinutes(10))
        val CODES_PER_LINK = RateLimit("consent.invitation.codes-per-link", tries = 5, per = Duration.ofMinutes(10))
        val CODE_CHECKS = RateLimit("consent.invitation.code-checks", tries = 20, per = Duration.ofMinutes(10))
    }
}
