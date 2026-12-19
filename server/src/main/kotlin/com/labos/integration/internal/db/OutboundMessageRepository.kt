package com.labos.integration.internal.db

import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.integration.OutboundMessage
import com.labos.integration.internal.db.jooq.Tables.OUTBOUND_MESSAGE
import com.labos.integration.internal.domain.FailedMessage
import com.labos.integration.internal.domain.MessageStatus
import com.labos.integration.internal.domain.StoredMessage
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.JSONB
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue
import java.time.Instant

/** The current lab's outbound messages. Row-level security limits every query to that lab. */
@Repository
internal class OutboundMessageRepository(
    private val dsl: DSLContext,
    private val json: JsonMapper,
) {
    fun insert(
        id: MessageId,
        message: OutboundMessage,
        language: String,
        at: Instant,
    ) {
        dsl
            .insertInto(OUTBOUND_MESSAGE)
            .set(OUTBOUND_MESSAGE.ID, id.value)
            .set(OUTBOUND_MESSAGE.TENANT_ID, TenantContext.current().value)
            .set(OUTBOUND_MESSAGE.CHANNEL, message.channel.code)
            .set(OUTBOUND_MESSAGE.RECIPIENT, message.recipient)
            .set(OUTBOUND_MESSAGE.TEMPLATE, message.template)
            .set(OUTBOUND_MESSAGE.LANGUAGE, language)
            .set(OUTBOUND_MESSAGE.PARAMETERS, JSONB.valueOf(json.writeValueAsString(message.parameters)))
            .set(OUTBOUND_MESSAGE.SENSITIVE, message.sensitive)
            .set(OUTBOUND_MESSAGE.STATUS, MessageStatus.QUEUED.code)
            .set(OUTBOUND_MESSAGE.QUEUED_AT, at.atUtc())
            .set(OUTBOUND_MESSAGE.RETENTION_CLASS, RETENTION_CLASS)
            .execute()
    }

    fun find(id: MessageId): StoredMessage? =
        dsl.selectFrom(OUTBOUND_MESSAGE).where(OUTBOUND_MESSAGE.ID.eq(id.value)).fetchOne { record ->
            StoredMessage(
                id = MessageId(record.id),
                channel = MessageChannel.fromCode(record.channel),
                recipient = record.recipient,
                template = record.template,
                language = record.language,
                parameters = record.parameters?.let { json.readValue<Map<String, String>>(it.data()) },
                sensitive = record.sensitive,
                status = MessageStatus.fromCode(record.status),
                attempts = record.attempts,
            )
        }

    /** The lab's latest [limit] messages that failed for good, the latest failure first. */
    fun failed(limit: Int): List<FailedMessage> =
        dsl
            .select(
                OUTBOUND_MESSAGE.ID,
                OUTBOUND_MESSAGE.CHANNEL,
                OUTBOUND_MESSAGE.TEMPLATE,
                OUTBOUND_MESSAGE.ATTEMPTS,
                OUTBOUND_MESSAGE.LAST_ERROR,
                OUTBOUND_MESSAGE.QUEUED_AT,
                OUTBOUND_MESSAGE.FAILED_AT,
            ).from(OUTBOUND_MESSAGE)
            .where(OUTBOUND_MESSAGE.STATUS.eq(MessageStatus.FAILED.code))
            .orderBy(OUTBOUND_MESSAGE.FAILED_AT.desc(), OUTBOUND_MESSAGE.ID)
            .limit(limit)
            .fetch { record ->
                FailedMessage(
                    id = MessageId(record.value1()),
                    channel = MessageChannel.fromCode(record.value2()),
                    template = record.value3(),
                    attempts = record.value4(),
                    lastError = record.value5(),
                    queuedAt = record.value6().toInstant(),
                    failedAt = checkNotNull(record.value7()) { "A failed message has its failure time" }.toInstant(),
                )
            }

    /** Records that the provider accepted queued message [id]; false if it was no longer queued. */
    fun markSent(
        id: MessageId,
        providerMessageId: String,
        at: Instant,
        erase: Boolean,
    ): Boolean =
        dsl
            .update(OUTBOUND_MESSAGE)
            .set(OUTBOUND_MESSAGE.STATUS, MessageStatus.SENT.code)
            .set(OUTBOUND_MESSAGE.SENT_AT, at.atUtc())
            .set(OUTBOUND_MESSAGE.PROVIDER_MESSAGE_ID, providerMessageId)
            .set(OUTBOUND_MESSAGE.ATTEMPTS, OUTBOUND_MESSAGE.ATTEMPTS.plus(1))
            .set(OUTBOUND_MESSAGE.PARAMETERS, parametersKeptUnless(erase))
            .where(OUTBOUND_MESSAGE.ID.eq(id.value), OUTBOUND_MESSAGE.STATUS.eq(MessageStatus.QUEUED.code))
            .execute() == 1

    /** Counts a failed attempt to send queued message [id], and why it failed. */
    fun recordFailedAttempt(
        id: MessageId,
        error: String,
    ) {
        dsl
            .update(OUTBOUND_MESSAGE)
            .set(OUTBOUND_MESSAGE.ATTEMPTS, OUTBOUND_MESSAGE.ATTEMPTS.plus(1))
            .set(OUTBOUND_MESSAGE.LAST_ERROR, error.take(MAX_ERROR_LENGTH))
            .where(OUTBOUND_MESSAGE.ID.eq(id.value), OUTBOUND_MESSAGE.STATUS.eq(MessageStatus.QUEUED.code))
            .execute()
    }

    /** Gives up on queued message [id]; false if it was no longer queued. */
    fun markFailed(
        id: MessageId,
        at: Instant,
        erase: Boolean,
    ): Boolean =
        dsl
            .update(OUTBOUND_MESSAGE)
            .set(OUTBOUND_MESSAGE.STATUS, MessageStatus.FAILED.code)
            .set(OUTBOUND_MESSAGE.FAILED_AT, at.atUtc())
            .set(OUTBOUND_MESSAGE.PARAMETERS, parametersKeptUnless(erase))
            .where(OUTBOUND_MESSAGE.ID.eq(id.value), OUTBOUND_MESSAGE.STATUS.eq(MessageStatus.QUEUED.code))
            .execute() == 1

    /** The values as they are, or null to erase them. */
    private fun parametersKeptUnless(erase: Boolean): Field<JSONB?> =
        if (erase) DSL.inline(null, OUTBOUND_MESSAGE.PARAMETERS) else OUTBOUND_MESSAGE.PARAMETERS

    private companion object {
        const val RETENTION_CLASS = "integration.outbound-message"
        const val MAX_ERROR_LENGTH = 200
    }
}
