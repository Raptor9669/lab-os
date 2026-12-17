package com.labos.integration.events

import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * The provider took a queued message to send (REQ-INTG-001). Whether it then reached the phone, or
 * was read, comes from the provider's status webhooks, once a provider is chosen (guide §12.2).
 */
data class MessageSent(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val messageId: MessageId,
    val channel: MessageChannel,
) : TenantEvent

/** A queued message failed for good: its retries ran out, and it won't be sent (REQ-INTG-001). */
data class MessageFailed(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val messageId: MessageId,
    val channel: MessageChannel,
) : TenantEvent
