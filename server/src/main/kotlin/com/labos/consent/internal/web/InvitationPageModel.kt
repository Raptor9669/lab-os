package com.labos.consent.internal.web

import com.labos.consent.internal.app.InvitationPage
import com.labos.consent.internal.domain.NoticeText
import com.labos.integration.MessageChannel
import com.labos.platform.IST
import org.springframework.web.util.UriComponentsBuilder
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * What the patient sent with the page's form, or carries in its address after a code was sent.
 * Every value is text as it arrived, so a malformed one is an error on the page, never a failure.
 */
internal data class AnswerForm(
    val lang: String? = null,
    val notice: String? = null,
    val purpose: List<String>? = null,
    val mobile: String? = null,
    val via: String? = null,
    val check: String? = null,
    val code: String? = null,
    val guardian: String? = null,
) {
    val guardianName: String? get() = guardian?.trim()?.ifEmpty { null }
    val mobileIndex: Int? get() = mobile?.toIntOrNull()?.takeIf { it >= 0 }
    val channel: MessageChannel? get() = MessageChannel.TEXT.firstOrNull { it.code == via }
    val checkId: UUID? get() = check?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    val noticeVersion: Int? get() = notice?.toIntOrNull()
    val purposes: List<String> get() = purpose.orEmpty().distinct()

    override fun toString(): String = "AnswerForm(lang=$lang, notice=$notice, purposes=$purpose)"
}

/** A problem with what the patient sent: the field it is about, as the page's element ID, and its message. */
internal data class PageError(
    val field: String,
    val message: String,
)

/** A message across the page, about the step the patient is on. */
internal data class PageAlert(
    val message: String,
    val kind: String = "error",
)

/**
 * Everything the consent page shows, formatted in advance (ADR-013): the template only loops and
 * branches over it. Message keys are under `consent.invitation.`.
 */
internal data class InvitationPageView(
    val labName: String,
    val initials: String,
    val language: String,
    val languages: List<LanguageLink>,
    val notice: NoticeView,
    val noticeVersion: Int,
    val sendAction: String,
    val recordAction: String,
    /** Whether the patient may be under 18, so a parent or guardian chooses for them (ADR-132). */
    val child: Boolean,
    val mobiles: List<MobileOption>,
    /** The first number's element, which a problem with the numbers points at. */
    val firstMobileId: String,
    val channels: List<ChannelOption>,
    /** The code sent through this page, once there is one. */
    val sent: SentCode?,
    val errors: List<PageError>,
    val alert: PageAlert?,
    /** What the patient recorded, once they have; the page then shows only that. */
    val recorded: Recorded?,
) {
    fun errorFor(field: String): String? = errors.firstOrNull { it.field == field }?.message

    data class LanguageLink(
        val code: String,
        val name: String,
        val href: String,
        val current: Boolean,
    )

    data class NoticeView(
        val title: String,
        val introduction: List<String>,
        val purposes: List<PurposeView>,
        val sections: List<SectionView>,
    )

    data class PurposeView(
        val code: String,
        val title: String,
        val description: List<String>,
        val data: List<String>,
        val ticked: Boolean,
    )

    data class SectionView(
        val heading: String,
        val paragraphs: List<String>,
    )

    data class MobileOption(
        val index: Int,
        val lastFour: String,
        val relationship: String,
        val checked: Boolean,
    )

    data class ChannelOption(
        val code: String,
        val checked: Boolean,
    )

    data class SentCode(
        val checkId: UUID,
        val lastFour: String,
        val channel: String,
        val until: String,
        /** What the page asks of the parent or guardian who chooses; null when only the patient can. */
        val guardian: GuardianField? = null,
    )

    data class GuardianField(
        val required: Boolean,
        val name: String,
    )

    data class Recorded(
        val date: String,
        val lastFour: String,
        val given: List<String>,
        val phone: String,
    )
}

/** The element of the first number a code can go to; the numbers keep their places on the record. */
internal val InvitationPage.firstMobileId: String get() = "mobile-${mobiles.firstOrNull()?.index ?: 0}"

/** Builds the consent page's view for [page], in [language], as [form] left it. */
internal class InvitationPageViews(
    private val token: String,
) {
    val pagePath: String = "/c/$token"

    fun view(
        page: InvitationPage,
        language: String,
        form: AnswerForm,
        errors: List<PageError> = emptyList(),
        alert: PageAlert? = null,
    ): InvitationPageView {
        val notice = page.notice
        val sent =
            page.check?.let { check ->
                val guardian =
                    InvitationPageView
                        .GuardianField(required = page.child, name = form.guardianName.orEmpty())
                        .takeIf { page.child || check.relationship == GUARDIAN }
                InvitationPageView.SentCode(check.id, check.mobileLastFour, check.channel.code, time(check.expiresAt), guardian)
            }
        val text = notice.texts.first { it.language == language }
        val ticked = form.purposes.filter { it in notice.purposes }.toSet()
        val selectedMobile = form.mobileIndex ?: page.mobiles.singleOrNull()?.index
        val selectedChannel = form.channel ?: MessageChannel.SMS
        return InvitationPageView(
            labName = notice.details.fiduciaryName,
            initials = page.initials,
            language = language,
            languages =
                notice.languages.map { code ->
                    val href = pageLink(form.copy(lang = code), sent?.checkId)
                    InvitationPageView.LanguageLink(code, languageName(code), href, current = code == language)
                },
            notice = text.toView(ticked),
            noticeVersion = notice.number,
            sendAction = "$pagePath/code",
            recordAction = pagePath,
            child = page.child,
            mobiles =
                page.mobiles.map { (index, mobile) ->
                    InvitationPageView.MobileOption(index, mobile.lastFour, mobile.relationship, index == selectedMobile)
                },
            firstMobileId = page.firstMobileId,
            channels = MessageChannel.TEXT.map { InvitationPageView.ChannelOption(it.code, it == selectedChannel) },
            sent = sent,
            errors = errors,
            alert = alert,
            recorded =
                page.capture?.let { capture ->
                    val titles = notice.texts.firstOrNull { it.language == capture.language } ?: text
                    InvitationPageView.Recorded(
                        date = DATE.format(capture.capturedAt.atZone(IST)),
                        lastFour = capture.mobileLastFour,
                        given = titles.purposes.filter { it.code in capture.given }.map { it.title },
                        phone = notice.details.contactPhone,
                    )
                },
        )
    }

    /** The page's own address, keeping the patient's place: their language, ticks, number, channel and code sent. */
    fun pageLink(
        form: AnswerForm,
        checkId: UUID?,
    ): String =
        UriComponentsBuilder
            .fromPath(pagePath)
            .apply {
                form.lang?.let { queryParam("lang", it) }
                form.purposes.forEach { queryParam("purpose", it) }
                form.mobileIndex?.let { queryParam("mobile", it) }
                form.channel?.let { queryParam("via", it.code) }
                checkId?.let { queryParam("check", it) }
            }.encode()
            .build()
            .toUriString()

    private fun NoticeText.toView(ticked: Set<String>): InvitationPageView.NoticeView =
        InvitationPageView.NoticeView(
            title = title,
            introduction = introduction,
            purposes =
                purposes.map {
                    InvitationPageView.PurposeView(it.code, it.title, it.description, it.data, it.code in ticked)
                },
            sections = sections.map { InvitationPageView.SectionView(it.heading, it.paragraphs) },
        )

    companion object {
        private const val GUARDIAN = "guardian"
        private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        /** A language's own name for itself, such as हिन्दी for `hi`, so anyone can find theirs. */
        fun languageName(code: String): String {
            val locale = Locale.forLanguageTag(code)
            return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
        }

        fun time(instant: Instant): String = TIME.format(instant.atZone(IST))
    }
}
