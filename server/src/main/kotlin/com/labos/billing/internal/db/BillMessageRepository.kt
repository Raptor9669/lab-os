package com.labos.billing.internal.db

import com.labos.billing.BillId
import com.labos.billing.internal.db.jooq.Tables.BILL_MESSAGE
import com.labos.billing.internal.domain.BillMessage
import com.labos.integration.MessageChannel
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** The messages the current lab's bills were sent in (ADR-159). Row-level security limits every query to that lab. */
@Repository
internal class BillMessageRepository(
    private val dsl: DSLContext,
) {
    fun insert(message: BillMessage) {
        dsl
            .insertInto(BILL_MESSAGE)
            .set(BILL_MESSAGE.ID, message.id)
            .set(BILL_MESSAGE.TENANT_ID, TenantContext.current().value)
            .set(BILL_MESSAGE.BILL_ID, message.billId.value)
            .set(BILL_MESSAGE.CHANNEL, message.channel.code)
            .set(BILL_MESSAGE.MESSAGE_ID, message.messageId)
            .set(BILL_MESSAGE.SENT_AT, message.at.atUtc())
            .set(BILL_MESSAGE.SENT_BY, message.by.value)
            .execute()
    }

    /** The latest message of each of [bills] that has one. */
    fun latest(bills: Collection<BillId>): Map<BillId, BillMessage> =
        dsl
            .select(BILL_MESSAGE.asterisk())
            .distinctOn(BILL_MESSAGE.BILL_ID)
            .from(BILL_MESSAGE)
            .where(BILL_MESSAGE.BILL_ID.`in`(bills.map { it.value }))
            .orderBy(BILL_MESSAGE.BILL_ID, BILL_MESSAGE.SENT_AT.desc())
            .fetchInto(BILL_MESSAGE)
            .associate { record ->
                val bill = BillId(record.billId)
                bill to
                    BillMessage(
                        id = record.id,
                        billId = bill,
                        channel = MessageChannel.fromCode(record.channel),
                        messageId = record.messageId,
                        at = record.sentAt.toInstant(),
                        by = UserId(record.sentBy),
                    )
            }
}
