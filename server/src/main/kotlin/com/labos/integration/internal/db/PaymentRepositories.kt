package com.labos.integration.internal.db

import com.labos.integration.Payee
import com.labos.integration.PaymentRequestId
import com.labos.integration.internal.db.jooq.Tables.PAYMENT_ACCOUNT
import com.labos.integration.internal.db.jooq.Tables.PAYMENT_REQUEST
import com.labos.integration.internal.db.jooq.Tables.WEBHOOK_INBOX
import com.labos.integration.internal.db.jooq.tables.records.PaymentAccountRecord
import com.labos.integration.internal.db.jooq.tables.records.PaymentRequestRecord
import com.labos.integration.internal.domain.PaymentAccount
import com.labos.integration.internal.domain.PaymentProvider
import com.labos.integration.internal.domain.PaymentRequestStatus
import com.labos.integration.internal.domain.StoredPaymentRequest
import com.labos.integration.internal.domain.WebhookOutcome
import com.labos.platform.Paise
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's payment-gateway accounts. Row-level security limits every query to that lab. */
@Repository
internal class PaymentAccountRepository(
    private val dsl: DSLContext,
) {
    fun insert(account: PaymentAccount) {
        dsl
            .insertInto(PAYMENT_ACCOUNT)
            .set(PAYMENT_ACCOUNT.ID, account.id)
            .set(PAYMENT_ACCOUNT.TENANT_ID, TenantContext.current().value)
            .set(PAYMENT_ACCOUNT.PROVIDER, account.provider.code)
            .set(PAYMENT_ACCOUNT.PAYEE_VPA, account.payee.vpa)
            .set(PAYMENT_ACCOUNT.PAYEE_NAME, account.payee.name)
            .set(PAYMENT_ACCOUNT.SEALED_SECRETS, account.sealedSecrets)
            .set(PAYMENT_ACCOUNT.CONNECTED_AT, account.connectedAt.atUtc())
            .set(PAYMENT_ACCOUNT.CONNECTED_BY, account.connectedBy.value)
            .execute()
    }

    fun find(id: UUID): PaymentAccount? = dsl.selectFrom(PAYMENT_ACCOUNT).where(PAYMENT_ACCOUNT.ID.eq(id)).fetchOne(::toAccount)

    /** The lab's connected account, locked until the transaction ends when [lock], so connecting again waits. */
    fun connected(lock: Boolean = false): PaymentAccount? =
        dsl
            .selectFrom(PAYMENT_ACCOUNT)
            .where(PAYMENT_ACCOUNT.DISCONNECTED_AT.isNull)
            .let { if (lock) it.forUpdate() else it }
            .fetchOne(::toAccount)

    fun disconnect(
        id: UUID,
        at: Instant,
        by: UserId,
    ) {
        dsl
            .update(PAYMENT_ACCOUNT)
            .set(PAYMENT_ACCOUNT.DISCONNECTED_AT, at.atUtc())
            .set(PAYMENT_ACCOUNT.DISCONNECTED_BY, by.value)
            .where(PAYMENT_ACCOUNT.ID.eq(id))
            .and(PAYMENT_ACCOUNT.DISCONNECTED_AT.isNull)
            .execute()
    }

    private fun toAccount(record: PaymentAccountRecord): PaymentAccount =
        PaymentAccount(
            id = record.id,
            provider = PaymentProvider.fromCode(record.provider),
            payee = Payee(record.payeeVpa, record.payeeName),
            sealedSecrets = record.sealedSecrets,
            connectedAt = record.connectedAt.toInstant(),
            connectedBy = UserId(record.connectedBy),
            disconnectedAt = record.disconnectedAt?.toInstant(),
        )
}

/** The UPI payments the current lab asked of its gateway accounts. */
@Repository
internal class PaymentRequestRepository(
    private val dsl: DSLContext,
) {
    fun insert(request: StoredPaymentRequest) {
        dsl
            .insertInto(PAYMENT_REQUEST)
            .set(PAYMENT_REQUEST.ID, request.id.value)
            .set(PAYMENT_REQUEST.TENANT_ID, TenantContext.current().value)
            .set(PAYMENT_REQUEST.ACCOUNT_ID, request.accountId)
            .set(PAYMENT_REQUEST.REFERENCE, request.reference)
            .set(PAYMENT_REQUEST.AMOUNT_PAISE, request.amount.value)
            .set(PAYMENT_REQUEST.GATEWAY_ORDER_ID, request.gatewayOrderId)
            .set(PAYMENT_REQUEST.UPI_URI, request.upiUri)
            .set(PAYMENT_REQUEST.REQUESTED_AT, request.requestedAt.atUtc())
            .set(PAYMENT_REQUEST.EXPIRES_AT, request.expiresAt.atUtc())
            .set(PAYMENT_REQUEST.STATUS, request.status.code)
            .execute()
    }

    fun withReference(reference: String): StoredPaymentRequest? =
        dsl.selectFrom(PAYMENT_REQUEST).where(PAYMENT_REQUEST.REFERENCE.eq(reference)).fetchOne(::toRequest)

    /** Request [id], locked until the transaction ends. */
    fun lock(id: PaymentRequestId): StoredPaymentRequest? =
        dsl.selectFrom(PAYMENT_REQUEST).where(PAYMENT_REQUEST.ID.eq(id.value)).forUpdate().fetchOne(::toRequest)

    /** The request the gateway knows as [orderId] under [account], locked until the transaction ends. */
    fun lockOrder(
        account: UUID,
        orderId: String,
    ): StoredPaymentRequest? =
        dsl
            .selectFrom(PAYMENT_REQUEST)
            .where(PAYMENT_REQUEST.ACCOUNT_ID.eq(account))
            .and(PAYMENT_REQUEST.GATEWAY_ORDER_ID.eq(orderId))
            .forUpdate()
            .fetchOne(::toRequest)

    fun markPaid(
        id: PaymentRequestId,
        upiReference: String,
        at: Instant,
    ) {
        dsl
            .update(PAYMENT_REQUEST)
            .set(PAYMENT_REQUEST.STATUS, PaymentRequestStatus.PAID.code)
            .set(PAYMENT_REQUEST.UTR, upiReference)
            .set(PAYMENT_REQUEST.PAID_AT, at.atUtc())
            .where(PAYMENT_REQUEST.ID.eq(id.value))
            .execute()
    }

    fun markCancelled(
        id: PaymentRequestId,
        at: Instant,
    ) {
        dsl
            .update(PAYMENT_REQUEST)
            .set(PAYMENT_REQUEST.STATUS, PaymentRequestStatus.CANCELLED.code)
            .set(PAYMENT_REQUEST.CANCELLED_AT, at.atUtc())
            .where(PAYMENT_REQUEST.ID.eq(id.value))
            .and(PAYMENT_REQUEST.STATUS.eq(PaymentRequestStatus.OPEN.code))
            .execute()
    }

    private fun toRequest(record: PaymentRequestRecord): StoredPaymentRequest =
        StoredPaymentRequest(
            id = PaymentRequestId(record.id),
            accountId = record.accountId,
            reference = record.reference,
            amount = Paise(record.amountPaise),
            gatewayOrderId = record.gatewayOrderId,
            upiUri = record.upiUri,
            requestedAt = record.requestedAt.toInstant(),
            expiresAt = record.expiresAt.toInstant(),
            status = PaymentRequestStatus.fromCode(record.status),
        )
}

/** Each gateway webhook event the current lab received, once. */
@Repository
internal class WebhookInboxRepository(
    private val dsl: DSLContext,
) {
    /**
     * Keeps [eventId] under [account], or returns false when it is already kept. A second delivery
     * of the same event waits on the first's row until that transaction ends, so only one goes on.
     */
    fun claim(
        account: UUID,
        eventId: String,
        at: Instant,
    ): Boolean =
        dsl
            .insertInto(WEBHOOK_INBOX)
            .set(WEBHOOK_INBOX.TENANT_ID, TenantContext.current().value)
            .set(WEBHOOK_INBOX.ACCOUNT_ID, account)
            .set(WEBHOOK_INBOX.EVENT_ID, eventId)
            .set(WEBHOOK_INBOX.RECEIVED_AT, at.atUtc())
            .set(WEBHOOK_INBOX.OUTCOME, WebhookOutcome.IGNORED.code)
            .onConflictDoNothing()
            .execute() == 1

    fun record(
        account: UUID,
        eventId: String,
        outcome: WebhookOutcome,
    ) {
        dsl
            .update(WEBHOOK_INBOX)
            .set(WEBHOOK_INBOX.OUTCOME, outcome.code)
            .where(WEBHOOK_INBOX.ACCOUNT_ID.eq(account))
            .and(WEBHOOK_INBOX.EVENT_ID.eq(eventId))
            .execute()
    }
}
