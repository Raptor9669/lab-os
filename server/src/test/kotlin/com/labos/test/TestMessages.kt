package com.labos.test

import com.labos.integration.MessageId
import com.labos.integration.internal.adapters.RenderedMessage
import com.labos.integration.internal.adapters.fake.FakeEmailSender
import com.labos.integration.internal.adapters.fake.FakeMessageSender
import com.labos.integration.internal.app.DeliverMessage
import com.labos.integration.internal.app.DeliveryQueue
import com.labos.platform.TenantId
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component

/**
 * The text messages tests send. The scheduler is off in tests, so this delivers what is queued,
 * as the scheduler would once each queuing transaction commits, and reads what the fake sent.
 */
@Component
internal class TestMessages(
    private val dsl: DSLContext,
    private val deliver: DeliverMessage,
    private val fake: FakeMessageSender,
    private val fakeEmail: FakeEmailSender,
) {
    /** Delivers every queued message. */
    fun deliverQueued() = eachQueued(deliver::deliver)

    /** Gives up on every queued message, as the scheduler does once a message's retries run out. */
    fun failQueued() = eachQueued(deliver::giveUp)

    private fun eachQueued(settle: (TenantId, MessageId) -> Unit) {
        dsl
            .select(INSTANCE)
            .from(SCHEDULED_TASKS)
            .where(TASK.eq(DeliveryQueue.TASK_NAME))
            .fetch(INSTANCE)
            .forEach { instance ->
                val (tenant, message) = DeliveryQueue.parse(instance)
                settle(tenant, message)
                dsl.deleteFrom(SCHEDULED_TASKS).where(TASK.eq(DeliveryQueue.TASK_NAME), INSTANCE.eq(instance)).execute()
            }
    }

    /** The messages sent to [mobile], newest first, once everything queued is delivered. */
    fun sentTo(mobile: String): List<RenderedMessage> {
        deliverQueued()
        return fake.sentTo(mobile)
    }

    /** The emails sent to [address], newest first, once everything queued is delivered. */
    fun emailsTo(address: String): List<RenderedMessage> {
        deliverQueued()
        return fakeEmail.sentTo(address)
    }

    /** The latest one-time code sent to [mobile]. */
    fun latestCode(mobile: String): String = sentTo(mobile).first { it.template == "consent.mobile-check" }.parameters.getValue("code")

    /** The latest consent invitation's link sent to [mobile]. */
    fun latestInvitationLink(mobile: String): String = latestLink(mobile, "consent.invitation")

    /** The link in the latest message from [template] sent to [mobile]. */
    fun latestLink(
        mobile: String,
        template: String,
    ): String = sentTo(mobile).first { it.template == template }.parameters.getValue("link")

    private companion object {
        val SCHEDULED_TASKS = DSL.table("framework.scheduled_tasks")
        val TASK = DSL.field("task_name", String::class.java)
        val INSTANCE = DSL.field("task_instance", String::class.java)
    }
}
