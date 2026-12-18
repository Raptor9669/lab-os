package com.labos.integration.internal.app

import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.integration.events.MessageFailed
import com.labos.integration.events.MessageSent
import com.labos.integration.internal.adapters.MessageSender
import com.labos.integration.internal.adapters.RenderedMessage
import com.labos.integration.internal.db.OutboundMessageRepository
import com.labos.integration.internal.domain.MessageStatus
import com.labos.integration.internal.domain.MessageTemplate
import com.labos.integration.internal.domain.StoredMessage
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.nowMicros
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * Delivers one queued message through the provider (REQ-INTG-001). The provider is called between
 * two short transactions, never inside one (implementation guide §12.1).
 */
@Service
internal class DeliverMessage(
    private val messages: OutboundMessageRepository,
    private val templates: MessageTemplates,
    senders: List<MessageSender>,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)
    private val senders: Map<MessageChannel, MessageSender> =
        MessageChannel.entries.associateWith { channel ->
            val serving = senders.filter { channel in it.channels }
            check(serving.size == 1) {
                "Channel ${channel.code} needs one message sender, not ${serving.size}: name its provider in labos.integration.messaging"
            }
            serving.single()
        }

    /**
     * Sends [message] of [tenant], unless it was sent or given up on already: a delivery can run
     * twice. Throws [MessageNotSent] when the provider fails, so the job tries again later.
     */
    fun deliver(
        tenant: TenantId,
        message: MessageId,
    ) = asSystemIn(tenant) {
        val stored = transactions.execute { messages.find(message) }
        if (stored?.status != MessageStatus.QUEUED) {
            log.info("Message {} is no longer queued, so it is not sent again", message)
        } else {
            val providerId =
                try {
                    senders.getValue(stored.channel).send(rendered(stored))
                } catch (e: Exception) {
                    transactions.executeWithoutResult { messages.recordFailedAttempt(message, e.javaClass.name) }
                    throw MessageNotSent(message, e)
                }
            transactions.executeWithoutResult {
                val now = clock.nowMicros()
                if (messages.markSent(message, providerId, now, erase = stored.sensitive)) {
                    events.publishEvent(MessageSent(Ids.new(), tenant, now, message, stored.channel))
                }
            }
        }
    }

    /** Gives up on [message] of [tenant] once its retries have run out. */
    fun giveUp(
        tenant: TenantId,
        message: MessageId,
    ) = asSystemIn(tenant) {
        val stored = transactions.execute { messages.find(message) }
        val failed =
            stored?.status == MessageStatus.QUEUED &&
                transactions.execute {
                    val now = clock.nowMicros()
                    messages.markFailed(message, now, erase = stored.sensitive).also { marked ->
                        if (marked) events.publishEvent(MessageFailed(Ids.new(), tenant, now, message, stored.channel))
                    }
                } == true
        if (failed) log.warn("Message {} failed for good after {} attempts", message, stored.attempts)
    }

    private fun rendered(stored: StoredMessage): RenderedMessage {
        val template =
            checkNotNull(templates.find(stored.template)) { "Message ${stored.id} uses template ${stored.template}, which is gone" }
        val parameters = checkNotNull(stored.parameters) { "Message ${stored.id} is queued without its values" }
        return RenderedMessage(
            id = stored.id,
            channel = stored.channel,
            recipient = stored.recipient,
            template = stored.template,
            language = stored.language,
            parameters = parameters,
            text = template.render(stored.language, parameters),
            subject = if (stored.channel == MessageChannel.EMAIL) template.subject(stored.language, parameters) else null,
            senderName = if (stored.channel == MessageChannel.EMAIL) parameters.getValue(MessageTemplate.SENDER_NAME) else null,
        )
    }

    private fun asSystemIn(
        tenant: TenantId,
        work: () -> Unit,
    ) = TenantContext.runAs(tenant) { ActorContext.runAs(Actor.SYSTEM, work) }

    private companion object {
        val log = LoggerFactory.getLogger(DeliverMessage::class.java)
    }
}

/**
 * The provider didn't take a message. It names only the failure's kind, never its text, which may
 * quote the message.
 */
internal class MessageNotSent(
    message: MessageId,
    cause: Exception,
) : RuntimeException("Message $message was not sent: ${cause.javaClass.name}")
