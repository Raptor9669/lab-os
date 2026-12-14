package com.labos.consent.internal.web

import com.labos.consent.internal.ConsentPermissions
import com.labos.consent.internal.app.FindNotices
import com.labos.consent.internal.app.PublishNotice
import com.labos.consent.internal.web.api.NoticeTemplatesApi
import com.labos.consent.internal.web.api.NoticesApi
import com.labos.consent.internal.web.api.model.NoticeDetails
import com.labos.consent.internal.web.api.model.NoticePreview
import com.labos.consent.internal.web.api.model.NoticePublication
import com.labos.consent.internal.web.api.model.NoticeTemplateList
import com.labos.platform.ETags
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.UUID
import com.labos.consent.internal.web.api.model.Notice as NoticeView
import com.labos.consent.internal.web.api.model.NoticeVersion as NoticeVersionView

/** The lab's notices and the templates they come from (contract: contracts/openapi/consent/consent.yaml). */
@RestController
internal class ConsentController(
    private val publishNotice: PublishNotice,
    private val findNotices: FindNotices,
    private val idempotency: Idempotency,
) : NoticeTemplatesApi,
    NoticesApi {
    @Requires(ConsentPermissions.PUBLISH_NOTICE, Purpose.STATUTORY)
    override fun listNoticeTemplates(): ResponseEntity<NoticeTemplateList> =
        ResponseEntity.ok(NoticeTemplateList(publishNotice.templates().map { it.toView() }))

    @Requires(ConsentPermissions.PUBLISH_NOTICE, Purpose.STATUTORY)
    override fun previewNotice(
        template: String,
        templateVersion: Int,
        noticeDetails: NoticeDetails,
    ): ResponseEntity<NoticePreview> =
        ResponseEntity.ok(NoticePreview(publishNotice.preview(template, templateVersion, noticeDetails.toDetails()).map { it.toView() }))

    @Requires(ConsentPermissions.VIEW_NOTICE, Purpose.STATUTORY)
    override fun getNotice(template: String): ResponseEntity<NoticeView> {
        val notice = findNotices.notice(template)
        return ResponseEntity
            .ok()
            .eTag(ETags.of(notice.version))
            .body(notice.toView())
    }

    @Requires(ConsentPermissions.PUBLISH_NOTICE, Purpose.STATUTORY)
    override fun publishNotice(
        template: String,
        idempotencyKey: UUID,
        ifMatch: String,
        noticePublication: NoticePublication,
    ): ResponseEntity<NoticeVersionView> =
        idempotency
            .execute(idempotencyKey, PUBLISH_OPERATION, mapOf("template" to template, "publication" to noticePublication)) {
                val published =
                    publishNotice.publish(
                        template,
                        noticePublication.templateVersion,
                        ETags.expectedVersion(ifMatch),
                        noticePublication.details.toDetails(),
                    )
                IdempotentResponse.created(published.toView())
            }.toResponseEntity { version ->
                location(URI.create("$NOTICES/${version.template}/versions/${version.number}"))
                eTag(ETags.of(version.number))
            }

    @Requires(ConsentPermissions.VIEW_NOTICE, Purpose.STATUTORY)
    override fun getNoticeVersion(
        template: String,
        number: Int,
    ): ResponseEntity<NoticeVersionView> = ResponseEntity.ok(findNotices.version(template, number).toView())

    private companion object {
        const val NOTICES = "/api/v1/consent/notices"
        const val PUBLISH_OPERATION = "consent.notice.publish"
    }
}
