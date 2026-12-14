package com.labos.consent.internal.web

import com.labos.consent.internal.app.PrivacyLinks
import com.labos.consent.internal.app.PrivacyPage
import com.labos.consent.internal.domain.ConsentStatus
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.consent.internal.domain.PurposeConsent
import com.labos.platform.IST
import org.springframework.web.util.UriComponentsBuilder
import java.time.format.DateTimeFormatter

/** What the patient sent with the privacy page's form. Every value is text as it arrived. */
internal data class PrivacyForm(
    val lang: String? = null,
    val purpose: List<String>? = null,
    /** What the patient just did, after which the page reloads at its own address. */
    val done: String? = null,
) {
    val purposes: List<String> get() = purpose.orEmpty().distinct()
}

/**
 * Everything the privacy page shows, formatted in advance (ADR-013): the template only loops and
 * branches over it. Message keys are under `consent.privacy.`.
 */
internal data class PrivacyPageView(
    val labName: String,
    val initials: String,
    val language: String,
    val languages: List<InvitationPageView.LanguageLink>,
    val withdrawAction: String,
    val purposes: List<PurposeStanding>,
    val contactPhone: String,
    val contactEmail: String,
    val errors: List<PageError>,
    val alert: PageAlert?,
) {
    /** Whether the patient consents to anything they could withdraw. */
    val canWithdraw: Boolean get() = purposes.any { it.withdrawable }

    fun errorFor(field: String): String? = errors.firstOrNull { it.field == field }?.message

    data class PurposeStanding(
        val code: String,
        val title: String,
        /** A [ConsentStatus] code, for the message that says where the patient stands. */
        val status: String,
        val since: String?,
        val ticked: Boolean,
    ) {
        val withdrawable: Boolean get() = status == ConsentStatus.GIVEN.code
        val box: String get() = PrivacyPageViews.box(code)
    }
}

/** Builds the privacy page's view for [page], in [language], as [form] left it. */
internal class PrivacyPageViews(
    private val token: String,
) {
    val pagePath: String = "/${PrivacyLinks.PREFIX}/$token"

    fun view(
        page: PrivacyPage,
        language: String,
        form: PrivacyForm,
        errors: List<PageError> = emptyList(),
        alert: PageAlert? = null,
    ): PrivacyPageView {
        val notice = page.notice
        return PrivacyPageView(
            labName = notice.details.fiduciaryName,
            initials = page.initials,
            language = language,
            languages =
                notice.languages.map { code ->
                    val href = pageLink(lang = code)
                    InvitationPageView.LanguageLink(code, InvitationPageViews.languageName(code), href, current = code == language)
                },
            withdrawAction = "$pagePath/withdrawals",
            purposes = page.consents.purposes.map { it.toStanding(page, language, form.purposes) },
            contactPhone = notice.details.contactPhone,
            contactEmail = notice.details.contactEmail,
            errors = errors,
            alert = alert,
        )
    }

    /** The page's own address, in [lang], saying what the patient just did, if anything. */
    fun pageLink(
        lang: String? = null,
        done: String? = null,
    ): String =
        UriComponentsBuilder
            .fromPath(pagePath)
            .apply {
                lang?.let { queryParam("lang", it) }
                done?.let { queryParam("done", it) }
            }.encode()
            .build()
            .toUriString()

    private fun PurposeConsent.toStanding(
        page: PrivacyPage,
        language: String,
        ticked: List<String>,
    ): PrivacyPageView.PurposeStanding =
        PrivacyPageView.PurposeStanding(
            code = purpose,
            title =
                titleOf(purpose, page.notice, language)
                    ?: noticeVersion?.let { page.earlierNotices[it] }?.let { titleOf(purpose, it, language) }
                    ?: purpose,
            status = status.code,
            since = since?.let { DATE.format(it.atZone(IST)) },
            ticked = purpose in ticked,
        )

    /** [purpose]'s title in [notice], in [language] if the notice comes in it, else in the notice's first language. */
    private fun titleOf(
        purpose: String,
        notice: NoticeVersion,
        language: String,
    ): String? {
        val text = notice.texts.firstOrNull { it.language == language } ?: notice.texts.first()
        return text.purposes.firstOrNull { it.code == purpose }?.title
    }

    companion object {
        /** The ID of the page's section on consents. */
        const val CONSENTS = "consents"
        private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")

        /** The ID of the box that withdraws [purpose]. */
        fun box(purpose: String): String = "withdraw-$purpose"
    }
}
