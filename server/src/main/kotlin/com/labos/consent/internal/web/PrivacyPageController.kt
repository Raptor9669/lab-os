package com.labos.consent.internal.web

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.app.ManagePrivacy
import com.labos.consent.internal.app.PrivacyLinks
import com.labos.consent.internal.app.PrivacyPage
import com.labos.consent.internal.domain.ConsentStatus
import com.labos.consent.internal.domain.InvalidWithdrawal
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

/**
 * The patient's privacy page, opened from the link in a message from the lab (REQ-CONS-005,
 * ADR-032), rendered on the server and usable without JavaScript. The patient sees where they
 * stand on each purpose, ticks those they withdraw, and presses one button: fewer steps than
 * consenting took. The page then reloads at its own address, so reloading never sends anything twice.
 *
 * Every request runs as the patient the link names (`PatientLinkFilter`), and is rate-limited by
 * the address it comes from.
 */
@Controller
@PatientPage
@RequestMapping("/${PrivacyLinks.PREFIX}/{token}")
internal class PrivacyPageController(
    private val privacy: ManagePrivacy,
    private val pages: PatientPages,
    private val limits: RateLimits,
) {
    @GetMapping
    @Requires(ConsentPermissions.MANAGE_PRIVACY, Purpose.STATUTORY)
    fun show(
        @PathVariable token: String,
        form: PrivacyForm,
        request: HttpServletRequest,
    ): ModelAndView {
        limits.take(PAGES, pages.clientAddress(request))
        val alert = PageAlert("withdrawn", kind = "success").takeIf { form.done == DONE_WITHDRAWN }
        return render(token, privacy.open(linkToken(token)), form, request, alert = alert)
    }

    @PostMapping("/withdrawals")
    @Requires(ConsentPermissions.MANAGE_PRIVACY, Purpose.STATUTORY)
    fun withdraw(
        @PathVariable token: String,
        form: PrivacyForm,
        request: HttpServletRequest,
    ): ModelAndView {
        val address = pages.clientAddress(request)
        limits.take(PAGES, address)
        val link = linkToken(token)
        if (form.purposes.isEmpty()) {
            val page = privacy.open(link)
            val first = page.consents.purposes.firstOrNull { it.status == ConsentStatus.GIVEN }
            val error = PageError(first?.let { PrivacyPageViews.box(it.purpose) } ?: PrivacyPageViews.CONSENTS, "error.purpose")
            return render(token, page, form, request, errors = listOf(error), status = HttpStatus.BAD_REQUEST)
        }
        limits.take(WITHDRAWALS, address)
        return try {
            privacy.withdraw(link, form.purposes)
            ConsentPages.redirect(PrivacyPageViews(token).pageLink(lang = form.lang, done = DONE_WITHDRAWN))
        } catch (problem: ApplicationProblem) {
            withdrawalRefused(problem, token, form, request)
        }
    }

    /**
     * What the page shows when nothing was withdrawn: the patient's consents changed meanwhile,
     * such as in another tab, so the page shows them as they are now.
     */
    private fun withdrawalRefused(
        problem: ApplicationProblem,
        token: String,
        form: PrivacyForm,
        request: HttpServletRequest,
    ): ModelAndView =
        when (problem) {
            is InvalidWithdrawal -> {
                val page = privacy.open(linkToken(token))
                render(token, page, form.copy(purpose = null), request, alert = PageAlert("error.changed"), status = HttpStatus.CONFLICT)
            }

            else -> {
                throw problem
            }
        }

    private fun render(
        token: String,
        page: PrivacyPage,
        form: PrivacyForm,
        request: HttpServletRequest,
        errors: List<PageError> = emptyList(),
        alert: PageAlert? = null,
        status: HttpStatus = HttpStatus.OK,
    ): ModelAndView {
        val language = languageFor(page, form, request)
        pages.showIn(request, language)
        val view = PrivacyPageViews(token).view(page, language, form, errors, alert)
        return ModelAndView(VIEW, mapOf("page" to view), status)
    }

    private fun languageFor(
        page: PrivacyPage,
        form: PrivacyForm,
        request: HttpServletRequest,
    ): String = ConsentPages.languageFor(page.notice.languages, form.lang, request)

    /** The filter let the request through only for a well-formed token; anything else never gets here. */
    private fun linkToken(token: String): PatientLinkToken =
        PatientLinkToken.parse(token) ?: throw PermissionDenied(ConsentPermissions.MANAGE_PRIVACY)

    private companion object {
        const val VIEW = "consent/privacy"
        const val DONE_WITHDRAWN = "withdrawn"

        /** Opening and reloading the page: generous, since patients behind one network share an address. */
        val PAGES = RateLimit("consent.privacy.pages", tries = 120, per = Duration.ofMinutes(1))
        val WITHDRAWALS = RateLimit("consent.privacy.withdrawals", tries = 20, per = Duration.ofMinutes(10))
    }
}
