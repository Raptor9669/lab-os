package com.labos.integration.internal.web

import com.labos.integration.internal.app.FailedMessages
import com.labos.integration.internal.app.IntegrationPermissions
import com.labos.integration.internal.domain.FailedMessage
import com.labos.integration.internal.web.api.OpsMessagesApi
import com.labos.integration.internal.web.api.model.FailedMessageList
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.TenantId
import com.labos.platform.atUtc
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.integration.internal.web.api.model.FailedMessage as FailedMessageView

/** Each lab's messages that failed for good, for our own team (contract: contracts/openapi/integration/integration.yaml). */
@RestController
internal class OpsMessageController(
    private val failedMessages: FailedMessages,
) : OpsMessagesApi {
    @Requires(IntegrationPermissions.VIEW_FAILED_MESSAGES, Purpose.SUPPORT)
    override fun listFailedMessages(labId: UUID): ResponseEntity<FailedMessageList> =
        failedMessages.ofLab(TenantId(labId)).let { listed ->
            ResponseEntity.ok(FailedMessageList(listed.items.map { it.toView() }, listed.more))
        }
}

private fun FailedMessage.toView(): FailedMessageView =
    FailedMessageView(
        id = id.value,
        channel = FailedMessageView.Channel.forValue(channel.code),
        template = template,
        attempts = attempts,
        lastError = lastError,
        queuedAt = queuedAt.atUtc(),
        failedAt = failedAt.atUtc(),
    )
