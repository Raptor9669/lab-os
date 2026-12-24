package com.labos.integration.internal.app

import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.integration.internal.db.OutboundMessageRepository
import com.labos.platform.Ids
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Queues a message in the caller's transaction (REQ-INTG-001). It is a step of the caller's use
 * case, which checks the permission and records the audit event for what it does.
 */
@Service
internal class QueueMessage(
    private val templates: MessageTemplates,
    private val messages: OutboundMessageRepository,
    private val queue: DeliveryQueue,
    private val clock: Clock,
) : Messaging {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun send(message: OutboundMessage): MessageId {
        val template = requireNotNull(templates.find(message.template)) { "There is no message template ${message.template}" }
        template.check(message.parameters)
        require(message.channel != MessageChannel.EMAIL || template.byEmail) { "Message template ${message.template} has no email subject" }
        val id = MessageId(Ids.new())
        messages.insert(id, message, template.languageFor(message.language), clock.nowMicros())
        queue.deliver(id, message.notBefore)
        return id
    }
}
