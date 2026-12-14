package com.labos.consent.internal.web

import com.labos.consent.internal.app.PrivacyLinks
import com.labos.consent.internal.app.PrivacyPage
import com.labos.consent.internal.domain.BreachNoticeSection
import com.labos.consent.internal.domain.BreachNoticeTemplate
import com.labos.consent.internal.domain.ConsentStatus
import com.labos.consent.internal.domain.NoticeVersion
import com.labos.consent.internal.domain.PurposeConsent
import com.labos.consent.internal.domain.RequestOutcome
import com.labos.consent.internal.domain.RequestStatus
import com.labos.consent.internal.domain.RightsRequest
import com.labos.consent.internal.domain.RightsRequestType
import com.labos.platform.IST
import org.springframework.web.util.UriComponentsBuilder
import java.time.Instant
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
    /** The page for making a rights request, in the page's language. */
    val requestLink: String,
    val rights: List<Right>,
    val requests: List<RequestStanding>,
    val nominee: NomineeStanding?,
    val breaches: List<BreachNoticeShown>,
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

    /** A right the patient can ask the lab to act on, by its type's code, and the days the lab takes to answer. */
    data class Right(
        val type: String,
        val days: Long,
    )

    /** One of the patient's requests, and the lab's answer once it is closed. */
    data class RequestStanding(
        val type: String,
        val received: String,
        val due: String,
        /** A [RequestStatus] code. */
        val status: String,
        /** A [RequestOutcome] code, once answered. */
        val outcome: String?,
        val answered: String?,
        val response: String?,
        val kept: List<Kept>,
    )

    /** Records an erasure kept: what they are, how long they are kept, and the law that requires it. */
    data class Kept(
        val record: String,
        val period: String,
        val basis: String,
    )

    /** A breach notice the patient was told of, in the page's language when the notice has it. */
    data class BreachNoticeShown(
        val language: String,
        val title: String,
        val sent: String,
        val sections: List<BreachNoticeSection>,
    )

    data class NomineeStanding(
        val name: String,
        val relationship: String,
    )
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
            requestLink = RequestPageViews(token).pageLink(lang = language),
            rights = RightsRequestType.entries.map { PrivacyPageView.Right(it.code, page.periods.getValue(it).toDays()) },
            requests = page.requests.map { it.toStanding(page, language) },
            nominee = page.nominee?.let { PrivacyPageView.NomineeStanding(it.name, it.relationship) },
            breaches =
                page.breaches.map { breach ->
                    val notice =
                        breach.notice.firstOrNull { it.language == language }
                            ?: breach.notice.firstOrNull { it.language == BreachNoticeTemplate.DEFAULT_LANGUAGE }
                            ?: breach.notice.first()
                    PrivacyPageView.BreachNoticeShown(notice.language, notice.title, date(breach.addedAt), notice.sections)
                },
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

    private fun RightsRequest.toStanding(
        page: PrivacyPage,
        language: String,
    ): PrivacyPageView.RequestStanding =
        PrivacyPageView.RequestStanding(
            type = type.code,
            received = date(receivedAt),
            due = date(dueAt),
            status = status.code,
            outcome = closure?.outcome?.code,
            answered = closure?.let { date(it.closedAt) },
            response = closure?.response,
            kept =
                closure?.kept.orEmpty().mapNotNull { key ->
                    page.retention.firstOrNull { it.key == key }?.let {
                        PrivacyPageView.Kept(it.recordIn(language), it.periodIn(language), it.basisIn(language))
                    }
                },
        )

    private fun date(instant: Instant): String = DATE.format(instant.atZone(IST))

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
            since = since?.let(::date),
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

        /** What the patient just did, which the page says once it reloads. */
        const val DONE_WITHDRAWN = "withdrawn"
        const val DONE_REQUESTED = "requested"
        val DONE = setOf(DONE_WITHDRAWN, DONE_REQUESTED)
        private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")

        /** The ID of the box that withdraws [purpose]. */
        fun box(purpose: String): String = "withdraw-$purpose"
    }
}
