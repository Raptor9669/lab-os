package com.labos.consent.internal.web

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.app.ManagePrivacy
import com.labos.consent.internal.app.PrivacyLinks
import com.labos.consent.internal.app.RequestPage
import com.labos.consent.internal.domain.CodeExpired
import com.labos.consent.internal.domain.CodeLocked
import com.labos.consent.internal.domain.CodeUsed
import com.labos.consent.internal.domain.InvalidRightsRequest
import com.labos.consent.internal.domain.MobileNotOnRecord
import com.labos.consent.internal.domain.OneTimeCode
import com.labos.consent.internal.domain.RightsRequestType
import com.labos.consent.internal.domain.TooManyCodes
import com.labos.consent.internal.domain.WrongCode
import com.labos.platform.ApplicationProblem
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
import java.util.UUID

/**
 * The page where a patient makes a rights request, from their privacy page (REQ-CONS-006,
 * ADR-033), rendered on the server and usable without JavaScript. The patient chooses the type,
 * writes what they ask, sends themselves a code to a number on their record, and sends the request
 * with it. The address carries only the language and the type: what they wrote travels in the form,
 * so sending a code shows the page again rather than reloading it. Once the request is made, the
 * privacy page shows it, at its own address.
 *
 * Every request runs as the patient the link names (`PatientLinkFilter`), and is rate-limited by
 * the address it comes from, on top of the limits on codes per patient and per check.
 */
@Controller
@PatientPage
@RequestMapping("/${PrivacyLinks.PREFIX}/{token}/requests")
internal class RequestPageController(
    private val privacy: ManagePrivacy,
    private val pages: PatientPages,
    private val limits: RateLimits,
) {
    @GetMapping
    @Requires(ConsentPermissions.MANAGE_PRIVACY, Purpose.STATUTORY)
    fun show(
        @PathVariable token: String,
        form: RequestForm,
        request: HttpServletRequest,
    ): ModelAndView {
        limits.take(PAGES, pages.clientAddress(request))
        val step = Step(token, privacy.requestPage(linkToken(token), null), form.copy(code = null), request)
        val unchosen = form.step == STEP_TYPE && form.requestType == null
        return if (unchosen) render(step, errors = listOf(PageError(FIRST_TYPE, "error.type")), status = BAD_REQUEST) else render(step)
    }

    /** Sends a code, once what the patient wrote is complete, and shows the page again with it. */
    @PostMapping("/code")
    @Requires(ConsentPermissions.MANAGE_PRIVACY, Purpose.STATUTORY)
    fun sendCode(
        @PathVariable token: String,
        form: RequestForm,
        request: HttpServletRequest,
    ): ModelAndView {
        val address = pages.clientAddress(request)
        limits.take(PAGES, address)
        val link = linkToken(token)
        val type = form.requestType ?: return redirect(RequestPageViews(token).pageLink(lang = form.lang))
        val step = Step(token, privacy.requestPage(link, null), form.copy(check = null, code = null), request)
        val language = languageFor(step.page, form, request)
        val mobile = form.mobileIndex
        val channel = form.channel
        val errors =
            RequestPageViews.errorsFor(form.asked(type, language).problems(step.page.notice.languages)) +
                listOfNotNull(
                    PageError(FIRST_MOBILE, "error.mobile").takeIf { mobile == null },
                    PageError(FIRST_CHANNEL, "error.channel").takeIf { channel == null },
                )
        if (mobile == null || channel == null || errors.isNotEmpty()) return render(step, errors = errors, status = BAD_REQUEST)
        limits.take(CODES, address)
        limits.take(CODES_PER_LINK, link.hash)
        return try {
            val check = privacy.sendRequestCode(link, mobile, channel, language)
            render(step.copy(page = step.page.copy(check = check)), codeSent = true)
        } catch (problem: ApplicationProblem) {
            codeRefused(problem, step)
        }
    }

    /** Checks the code in a transaction of its own, so a wrong one counts, then makes the request. */
    @PostMapping
    @Requires(ConsentPermissions.MANAGE_PRIVACY, Purpose.STATUTORY)
    fun submit(
        @PathVariable token: String,
        form: RequestForm,
        request: HttpServletRequest,
    ): ModelAndView {
        val address = pages.clientAddress(request)
        limits.take(PAGES, address)
        val link = linkToken(token)
        val type = form.requestType ?: return redirect(RequestPageViews(token).pageLink(lang = form.lang))
        val step = Step(token, privacy.requestPage(link, form.checkId), form, request)
        // No code the page can confirm with, such as one used or expired meanwhile: the page offers a new one.
        val check = step.page.check ?: return render(step.withoutCode(), alert = PageAlert("error.code-gone"), status = UNPROCESSABLE)
        return make(step, link, type, check.id, address)
    }

    /** Makes the request of [type] in [step], confirmed by the code for [checkId], once what the patient sent is complete. */
    private fun make(
        step: Step,
        link: PatientLinkToken,
        type: RightsRequestType,
        checkId: UUID,
        address: String,
    ): ModelAndView {
        val code = step.form.code.orEmpty().filterNot(Char::isWhitespace)
        val language = languageFor(step.page, step.form, step.request)
        val asked = step.form.asked(type, language)
        val errors =
            RequestPageViews.errorsFor(asked.problems(step.page.notice.languages)) +
                listOfNotNull(PageError("code", "error.code").takeUnless { OneTimeCode.FORMAT.matches(code) })
        if (errors.isNotEmpty()) return render(step, errors = errors, status = BAD_REQUEST)
        limits.take(CODE_CHECKS, address)
        return try {
            privacy.checkRequestCode(link, checkId, code)
            limits.take(REQUESTS, address)
            privacy.makeRequest(link, asked, checkId, code)
            redirect(PrivacyPageViews(step.token).pageLink(lang = language, done = PrivacyPageViews.DONE_REQUESTED) + "#requests")
        } catch (problem: ApplicationProblem) {
            submitRefused(problem, step)
        }
    }

    /** What the page shows when no code could be sent; anything unforeseen is the patient pages' failure page. */
    private fun codeRefused(
        problem: ApplicationProblem,
        step: Step,
    ): ModelAndView =
        when (problem) {
            is TooManyCodes -> render(step, alert = PageAlert("error.too-many-codes"), status = UNPROCESSABLE)
            is MobileNotOnRecord -> render(step, errors = listOf(PageError(FIRST_MOBILE, "error.mobile-changed")), status = UNPROCESSABLE)
            else -> throw problem
        }

    /**
     * What the page shows when the request wasn't made, with what the patient wrote kept. A code
     * that can't confirm anything any more is dropped, so the page offers a new one.
     */
    private fun submitRefused(
        problem: ApplicationProblem,
        step: Step,
    ): ModelAndView =
        when (problem) {
            is WrongCode -> render(step, errors = listOf(PageError("code", "error.code-wrong")), status = BAD_REQUEST)
            is CodeLocked -> render(step.withoutCode(), alert = PageAlert("error.code-locked"), status = UNPROCESSABLE)
            is CodeExpired -> render(step.withoutCode(), alert = PageAlert("error.code-expired"), status = UNPROCESSABLE)
            is CodeUsed -> render(step.withoutCode(), alert = PageAlert("error.code-used"), status = UNPROCESSABLE)
            is InvalidRightsRequest -> render(step, errors = RequestPageViews.errorsFor(problem.fieldErrors), status = BAD_REQUEST)
            else -> throw problem
        }

    /** The page as the patient left it at one step. */
    private data class Step(
        val token: String,
        val page: RequestPage,
        val form: RequestForm,
        val request: HttpServletRequest,
    ) {
        fun withoutCode(): Step = copy(page = page.copy(check = null), form = form.copy(check = null, code = null))
    }

    private fun render(
        step: Step,
        errors: List<PageError> = emptyList(),
        alert: PageAlert? = null,
        status: HttpStatus = HttpStatus.OK,
        codeSent: Boolean = false,
    ): ModelAndView {
        val language = languageFor(step.page, step.form, step.request)
        pages.showIn(step.request, language)
        val view = RequestPageViews(step.token).view(step.page, language, step.form, errors, alert, codeSent)
        return ModelAndView(VIEW, mapOf("page" to view), status)
    }

    private fun languageFor(
        page: RequestPage,
        form: RequestForm,
        request: HttpServletRequest,
    ): String = ConsentPages.languageFor(page.notice.languages, form.lang, request)

    /** The filter let the request through only for a well-formed token; anything else never gets here. */
    private fun linkToken(token: String): PatientLinkToken =
        PatientLinkToken.parse(token) ?: throw PermissionDenied(ConsentPermissions.MANAGE_PRIVACY)

    private fun redirect(path: String): ModelAndView = ConsentPages.redirect(path)

    private companion object {
        const val VIEW = "consent/request"
        const val STEP_TYPE = "type"
        const val FIRST_TYPE = "type-access"
        const val FIRST_MOBILE = "mobile-0"
        const val FIRST_CHANNEL = "via-sms"
        val BAD_REQUEST = HttpStatus.BAD_REQUEST
        val UNPROCESSABLE = HttpStatus.UNPROCESSABLE_CONTENT

        /** Opening the page: generous, since patients behind one network share an address. */
        val PAGES = RateLimit("consent.requests.pages", tries = 120, per = Duration.ofMinutes(1))
        val CODES = RateLimit("consent.requests.codes", tries = 10, per = Duration.ofMinutes(10))
        val CODES_PER_LINK = RateLimit("consent.requests.codes-per-link", tries = 5, per = Duration.ofMinutes(10))
        val CODE_CHECKS = RateLimit("consent.requests.code-checks", tries = 20, per = Duration.ofMinutes(10))
        val REQUESTS = RateLimit("consent.requests.made", tries = 10, per = Duration.ofHours(1))
    }
}
