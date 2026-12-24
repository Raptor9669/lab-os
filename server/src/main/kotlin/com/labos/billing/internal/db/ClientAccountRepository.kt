package com.labos.billing.internal.db

import com.labos.billing.BillId
import com.labos.billing.internal.db.jooq.Tables.BILL
import com.labos.billing.internal.db.jooq.Tables.BILL_DUE
import com.labos.billing.internal.db.jooq.Tables.PAYER_RECEIPT
import com.labos.billing.internal.db.jooq.Tables.PAYMENT
import com.labos.billing.internal.db.jooq.Tables.REFUND
import com.labos.billing.internal.domain.AccountDues
import com.labos.billing.internal.domain.AccountEntry
import com.labos.billing.internal.domain.AccountEntryKind
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.domain.RefundKind
import com.labos.billing.internal.domain.RefundStatus
import com.labos.billing.internal.domain.RegisterPatient
import com.labos.billing.internal.domain.RegisterPeriod
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.atUtc
import com.labos.pricing.RateCardId
import com.labos.pricing.RateCardInfo
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Select
import org.jooq.TableOnConditionStep
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** Clients' accounts, read from the bills on their rate cards and what was paid and taken off them (ADR-156). */
@Repository
internal class ClientAccountRepository(
    private val dsl: DSLContext,
) {
    /**
     * What is due at [sites] on the bills of each of [cards] that has something due. A bill issued before bills
     * kept their card's ID counts for the card that has its name.
     */
    fun dues(
        sites: Collection<SiteId>,
        cards: Collection<RateCardInfo>,
    ): Map<RateCardId, AccountDues> {
        val known = cards.map { it.id }.toSet()
        val byName = cards.associate { it.name to it.id }
        val due = DSL.sum(BILL_DUE.DUE_PAISE)
        return dsl
            .select(BILL.RATE_CARD_ID, BILL.RATE_CARD_NAME, DSL.count(), due, DSL.min(BILL.ISSUED_AT))
            .from(BILL_DUE)
            .join(BILL)
            .on(BILL.ID.eq(BILL_DUE.BILL_ID))
            .where(BILL_DUE.DUE_PAISE.gt(0L), BILL_DUE.SITE_ID.`in`(sites.map { it.value }), BILL.RATE_CARD_NAME.isNotNull)
            .groupBy(BILL.RATE_CARD_ID, BILL.RATE_CARD_NAME)
            .fetch {
                val card = it[BILL.RATE_CARD_ID]?.let(::RateCardId)?.takeIf(known::contains) ?: byName[it[BILL.RATE_CARD_NAME]]
                card to AccountDues(it.value3(), Paise(it.value4().longValueExact()), it.value5()?.toInstant())
            }.mapNotNull { (card, dues) -> card?.let { it to dues } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, parts) -> parts.reduce(::together) }
    }

    /** What the movements of [card]'s account at [site] before [period] come to, in paise. */
    fun opening(
        site: SiteId,
        card: RateCardInfo,
        period: RegisterPeriod,
    ): Long {
        val movements = movements(site, card) { it.lt(period.start.atUtc()) }.asTable("movement")
        return dsl
            .select(DSL.sum(movements.field(AMOUNT)))
            .from(movements)
            .fetchSingle()
            .value1()
            ?.longValueExact() ?: 0L
    }

    /** The movements of [card]'s account at [site] in [period], in the order they happened; at most [limit]. */
    fun entries(
        site: SiteId,
        card: RateCardInfo,
        period: RegisterPeriod,
        limit: Int,
    ): List<AccountEntry> =
        movements(site, card) { it.ge(period.start.atUtc()).and(it.lt(period.end.atUtc())) }
            .let { dsl.selectFrom(it.asTable("movement")) }
            .orderBy(AT, BILL_NUMBER, AMOUNT.desc())
            .limit(limit)
            .fetch {
                AccountEntry(
                    at = it[AT].toInstant(),
                    kind = AccountEntryKind.fromCode(it[KIND]),
                    billId = BillId(it[BILL_ID]),
                    billNumber = it[BILL_NUMBER],
                    visitNumber = it[VISIT_NUMBER],
                    patient = RegisterPatient(it[PATIENT_NUMBER], it[PATIENT_NAME]),
                    cardReference = it[CARD_REFERENCE],
                    method = it[METHOD]?.let(PaymentMethod::fromCode),
                    reference = it[REFERENCE],
                    amount = it[AMOUNT],
                )
            }

    /**
     * Every movement of [card]'s account at [site] whose time is [within], as one list. Together, up to now, they
     * come to what is due on its bills: a refund gives money back and leaves its bill as it stands, so it is none.
     */
    private fun movements(
        site: SiteId,
        card: RateCardInfo,
        within: (Field<OffsetDateTime>) -> Condition,
    ): Select<out Record> {
        val account =
            BILL.SITE_ID
                .eq(site.value)
                .and(BILL.RATE_CARD_ID.eq(card.id.value).or(BILL.RATE_CARD_ID.isNull.and(BILL.RATE_CARD_NAME.eq(card.name))))
        val credited = REFUND.STATUS.eq(RefundStatus.ISSUED.code).and(REFUND.KIND.eq(RefundKind.CREDIT.code))
        val cancelled = REFUND.STATUS.eq(RefundStatus.ISSUED.code).and(RefundRepository.CANCELS)
        val received = DSL.coalesce(PAYMENT.REFERENCE, PAYER_RECEIPT.REFERENCE)
        val bills =
            movement(AccountEntryKind.BILL, BILL.ISSUED_AT, BILL.TOTAL_PAISE).from(BILL).where(account, within(BILL.ISSUED_AT))
        val payments =
            movement(AccountEntryKind.PAYMENT, PAYMENT.RECEIVED_AT, PAYMENT.AMOUNT_PAISE.neg(), PAYMENT.METHOD, received)
                .from(paid())
                .where(account, within(PAYMENT.RECEIVED_AT))
        val reversals =
            movement(AccountEntryKind.REVERSAL, PAYMENT.REVERSED_AT, PAYMENT.AMOUNT_PAISE, PAYMENT.METHOD, received)
                .from(paid())
                .where(account, within(PAYMENT.REVERSED_AT))
        val credits =
            movement(AccountEntryKind.CREDIT, REFUND.DECIDED_AT, REFUND.AMOUNT_PAISE.neg(), reference = REFUND.NUMBER)
                .from(refunded())
                .where(account, credited, within(REFUND.DECIDED_AT))
        val cancellations =
            movement(AccountEntryKind.CANCELLATION, REFUND.DECIDED_AT, unpaid().neg(), reference = REFUND.NUMBER)
                .from(refunded())
                .where(account, cancelled, within(REFUND.DECIDED_AT))
        return bills.unionAll(payments).unionAll(reversals).unionAll(credits).unionAll(cancellations)
    }

    private fun movement(
        kind: AccountEntryKind,
        at: Field<OffsetDateTime>,
        amount: Field<Long>,
        method: Field<String?> = DSL.castNull(SQLDataType.CLOB),
        reference: Field<String?> = DSL.castNull(SQLDataType.CLOB),
    ) = dsl.select(
        at.`as`(AT),
        DSL.inline(kind.code).`as`(KIND),
        BILL.ID.`as`(BILL_ID),
        BILL.NUMBER.`as`(BILL_NUMBER),
        BILL.VISIT_NUMBER.`as`(VISIT_NUMBER),
        BILL.PATIENT_NUMBER.`as`(PATIENT_NUMBER),
        BILL.PATIENT_NAME.`as`(PATIENT_NAME),
        BILL.RATE_CARD_REFERENCE.`as`(CARD_REFERENCE),
        method.`as`(METHOD),
        reference.`as`(REFERENCE),
        amount.`as`(AMOUNT),
    )

    private fun paid(): TableOnConditionStep<*> =
        PAYMENT
            .join(BILL)
            .on(BILL.ID.eq(PAYMENT.BILL_ID))
            .leftJoin(PAYER_RECEIPT)
            .on(PAYER_RECEIPT.ID.eq(PAYMENT.PAYER_RECEIPT_ID))

    private fun refunded(): TableOnConditionStep<*> = REFUND.join(BILL).on(BILL.ID.eq(REFUND.BILL_ID))

    /** What was still due on the cancelled bill when it was: a cancelled bill takes no payment and no credit after. */
    private fun unpaid(): Field<Long> {
        val credit = REFUND.`as`("credit")
        val paid =
            DSL.field(
                DSL.select(DSL.sum(PAYMENT.AMOUNT_PAISE)).from(PAYMENT).where(PAYMENT.BILL_ID.eq(BILL.ID), PAYMENT.REVERSED_AT.isNull),
            )
        val credited =
            DSL.field(
                DSL
                    .select(DSL.sum(credit.AMOUNT_PAISE))
                    .from(credit)
                    .where(credit.BILL_ID.eq(BILL.ID), credit.KIND.eq(RefundKind.CREDIT.code), credit.STATUS.eq(RefundStatus.ISSUED.code)),
            )
        return BILL.TOTAL_PAISE
            .minus(DSL.coalesce(paid, DSL.inline(0)))
            .minus(DSL.coalesce(credited, DSL.inline(0)))
            .cast(SQLDataType.BIGINT)
    }

    private fun together(
        one: AccountDues,
        other: AccountDues,
    ) = AccountDues(one.count + other.count, one.total + other.total, listOfNotNull(one.oldestIssuedAt, other.oldestIssuedAt).minOrNull())

    private companion object {
        val AT: Field<OffsetDateTime> = DSL.field(DSL.name("at"), OffsetDateTime::class.java)
        val KIND: Field<String> = DSL.field(DSL.name("kind"), String::class.java)
        val BILL_ID: Field<UUID> = DSL.field(DSL.name("bill_id"), UUID::class.java)
        val BILL_NUMBER: Field<String> = DSL.field(DSL.name("bill_number"), String::class.java)
        val VISIT_NUMBER: Field<String> = DSL.field(DSL.name("visit_number"), String::class.java)
        val PATIENT_NUMBER: Field<String> = DSL.field(DSL.name("patient_number"), String::class.java)
        val PATIENT_NAME: Field<String> = DSL.field(DSL.name("patient_name"), String::class.java)
        val CARD_REFERENCE: Field<String?> = DSL.field(DSL.name("card_reference"), String::class.java)
        val METHOD: Field<String?> = DSL.field(DSL.name("method"), String::class.java)
        val REFERENCE: Field<String?> = DSL.field(DSL.name("reference"), String::class.java)
        val AMOUNT: Field<Long> = DSL.field(DSL.name("amount"), Long::class.java)
    }
}
