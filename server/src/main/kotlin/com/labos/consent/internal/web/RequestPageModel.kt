package com.labos.consent.internal.web

import com.labos.consent.internal.app.RequestPage
import com.labos.consent.internal.domain.Nominee
import com.labos.consent.internal.domain.RequestAsked
import com.labos.consent.internal.domain.RightsRequest
import com.labos.consent.internal.domain.RightsRequestType
import com.labos.integration.MessageChannel
import com.labos.platform.FieldError
import org.springframework.web.util.UriComponentsBuilder
import java.util.UUID

/**
 * What the patient sent with the request page's form. Its address carries only the language and
 * the type, never what they wrote. Every value is text as it arrived, so a malformed one is an
 * error on the page, never a failure.
 */
internal data class RequestForm(
    val lang: String? = null,
    /** Set by the form that chooses the type, so choosing none is an error rather than a fresh page. */
    val step: String? = null,
    val type: String? = null,
    val mobile: String? = null,
    val via: String? = null,
    val check: String? = null,
    val code: String? = null,
    val details: String? = null,
    val nomineeName: String? = null,
    val nomineeRelationship: String? = null,
    val nomineeMobile: String? = null,
) {
    val requestType: RightsRequestType? get() = type?.let(RightsRequestType::fromCode)
    val mobileIndex: Int? get() = mobile?.toIntOrNull()?.takeIf { it >= 0 }
    val channel: MessageChannel? get() = MessageChannel.entries.firstOrNull { it.code == via }
    val checkId: UUID? get() = check?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    /** The request it asks, of [type], for the patient to be written to in [language]. */
    fun asked(
        type: RightsRequestType,
        language: String,
    ): RequestAsked =
        RequestAsked(
            type = type,
            details = details.orEmpty(),
            nominee =
                Nominee(
                    name = nomineeName.orEmpty().trim(),
                    relationship = nomineeRelationship.orEmpty(),
                    mobile = nomineeMobile.orEmpty().filterNot(Char::isWhitespace),
                ).takeIf { type == RightsRequestType.NOMINATION },
            language = language,
        )

    override fun toString(): String = "RequestForm(lang=$lang, type=$type)"
}

/**
 * Everything the request page shows, formatted in advance (ADR-013): the template only loops and
 * branches over it. Message keys are under `consent.request.`, and the rights under `consent.privacy.right.`.
 */
internal data class RequestPageView(
    val labName: String,
    val initials: String,
    val language: String,
    val languages: List<InvitationPageView.LanguageLink>,
    val backLink: String,
    val contactPhone: String,
    /** The same page with no type chosen, to choose another. */
    val restartLink: String,
    val action: String,
    val sendAction: String,
    val types: List<TypeOption>,
    /** The type chosen, once a code is sent. */
    val type: String?,
    val mobiles: List<InvitationPageView.MobileOption>,
    val channels: List<InvitationPageView.ChannelOption>,
    /** The code sent through this page, once there is one. */
    val sent: InvitationPageView.SentCode?,
    val details: String,
    val maxDetails: Int,
    val nominee: NomineeFields,
    val relationships: List<RelationshipOption>,
    val errors: List<PageError>,
    val alert: PageAlert?,
    /** Whether a code was just sent, so the page starts at the field for it. */
    val codeSent: Boolean,
) {
    val nominating: Boolean get() = type == RightsRequestType.NOMINATION.code

    fun errorFor(field: String): String? = errors.firstOrNull { it.field == field }?.message

    data class TypeOption(
        val code: String,
        val days: Long,
        val checked: Boolean,
    ) {
        val id: String get() = "type-$code"
    }

    data class NomineeFields(
        val name: String,
        val mobile: String,
    )

    data class RelationshipOption(
        val code: String,
        val selected: Boolean,
    )
}

/** Builds the request page's view for [page], in [language], as [form] left it. */
internal class RequestPageViews(
    private val token: String,
) {
    private val privacyPage = PrivacyPageViews(token)
    val pagePath: String = "${privacyPage.pagePath}/requests"

    fun view(
        page: RequestPage,
        language: String,
        form: RequestForm,
        errors: List<PageError> = emptyList(),
        alert: PageAlert? = null,
        codeSent: Boolean = false,
    ): RequestPageView {
        val notice = page.notice
        val sent =
            page.check?.let {
                InvitationPageView.SentCode(it.id, it.mobileLastFour, it.channel.code, InvitationPageViews.time(it.expiresAt))
            }
        val chosen = form.requestType
        val selectedMobile = form.mobileIndex ?: 0.takeIf { page.mobiles.size == 1 }
        val selectedChannel = form.channel ?: MessageChannel.SMS
        return RequestPageView(
            labName = notice.details.fiduciaryName,
            initials = page.initials,
            language = language,
            languages =
                notice.languages.map { code ->
                    val href = pageLink(lang = code, type = chosen)
                    InvitationPageView.LanguageLink(code, InvitationPageViews.languageName(code), href, current = code == language)
                },
            backLink = privacyPage.pageLink(lang = language),
            contactPhone = notice.details.contactPhone,
            restartLink = pageLink(lang = language),
            action = pagePath,
            sendAction = "$pagePath/code",
            types = RightsRequestType.entries.map { RequestPageView.TypeOption(it.code, page.periods.getValue(it).toDays(), it == chosen) },
            type = chosen?.code,
            mobiles =
                page.mobiles.mapIndexed { index, mobile ->
                    InvitationPageView.MobileOption(index, mobile.lastFour, mobile.relationship, index == selectedMobile)
                },
            channels = MessageChannel.entries.map { InvitationPageView.ChannelOption(it.code, it == selectedChannel) },
            sent = sent,
            details = form.details.orEmpty(),
            maxDetails = RightsRequest.MAX_TEXT,
            nominee = RequestPageView.NomineeFields(form.nomineeName.orEmpty(), form.nomineeMobile.orEmpty()),
            relationships = Nominee.RELATIONSHIPS.map { RequestPageView.RelationshipOption(it, it == form.nomineeRelationship) },
            errors = errors,
            alert = alert,
            codeSent = codeSent,
        )
    }

    /** The page's own address, in [lang], with [type] chosen, if any. */
    fun pageLink(
        lang: String? = null,
        type: RightsRequestType? = null,
    ): String =
        UriComponentsBuilder
            .fromPath(pagePath)
            .apply {
                lang?.let { queryParam("lang", it) }
                type?.let { queryParam("type", it.code) }
            }.encode()
            .build()
            .toUriString()

    companion object {
        /** The page's error for each problem with what the patient wrote, at the element it is about. */
        fun errorsFor(problems: List<FieldError>): List<PageError> =
            problems.map { problem ->
                when (problem.field) {
                    "details" -> {
                        PageError("details", if (problem.code == "Size") "error.details-size" else "error.details")
                    }

                    "nominee.name" -> {
                        PageError(
                            "nominee-name",
                            if (problem.code ==
                                "Size"
                            ) {
                                "error.nominee-name-size"
                            } else {
                                "error.nominee-name"
                            },
                        )
                    }

                    "nominee.relationship" -> {
                        PageError("nominee-relationship", "error.nominee-relationship")
                    }

                    "nominee.mobile" -> {
                        PageError("nominee-mobile", "error.nominee-mobile")
                    }

                    else -> {
                        error("The request page has no field for ${problem.field}")
                    }
                }
            }
    }
}
