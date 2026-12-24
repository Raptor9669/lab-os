package com.labos.orders.internal.db

import com.labos.orders.VisitId
import com.labos.orders.internal.db.jooq.Tables.RATE_CARD_CORRECTION
import com.labos.orders.internal.db.jooq.tables.records.RateCardCorrectionRecord
import com.labos.orders.internal.domain.NamedCard
import com.labos.orders.internal.domain.RateCardCorrection
import com.labos.platform.Paise
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.pricing.RateCardId
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** The corrections of the rate cards of the current lab's visits (ADR-153). Row-level security limits every query to that lab. */
@Repository
internal class RateCardCorrectionRepository(
    private val dsl: DSLContext,
) {
    fun insert(correction: RateCardCorrection) {
        dsl
            .insertInto(RATE_CARD_CORRECTION)
            .set(RATE_CARD_CORRECTION.ID, correction.id)
            .set(RATE_CARD_CORRECTION.TENANT_ID, TenantContext.current().value)
            .set(RATE_CARD_CORRECTION.VISIT_ID, correction.visitId.value)
            .set(RATE_CARD_CORRECTION.PREVIOUS_CARD_ID, correction.previous?.id?.value)
            .set(RATE_CARD_CORRECTION.PREVIOUS_CARD_NAME, correction.previous?.name)
            .set(RATE_CARD_CORRECTION.PREVIOUS_REFERENCE, correction.previousReference)
            .set(RATE_CARD_CORRECTION.PREVIOUS_TOTAL_PAISE, correction.previousTotal.value)
            .set(RATE_CARD_CORRECTION.CARD_ID, correction.corrected?.id?.value)
            .set(RATE_CARD_CORRECTION.CARD_NAME, correction.corrected?.name)
            .set(RATE_CARD_CORRECTION.TOTAL_PAISE, correction.total.value)
            .set(RATE_CARD_CORRECTION.REASON, correction.reason)
            .set(RATE_CARD_CORRECTION.CORRECTED_BY, correction.correctedBy.value)
            .set(RATE_CARD_CORRECTION.CORRECTED_AT, correction.correctedAt.atUtc())
            .execute()
    }

    /** [visit]'s corrections, the first first. */
    fun ofVisit(visit: VisitId): List<RateCardCorrection> =
        dsl
            .selectFrom(RATE_CARD_CORRECTION)
            .where(RATE_CARD_CORRECTION.VISIT_ID.eq(visit.value))
            .orderBy(RATE_CARD_CORRECTION.CORRECTED_AT, RATE_CARD_CORRECTION.ID)
            .fetch(::toCorrection)

    private fun toCorrection(record: RateCardCorrectionRecord): RateCardCorrection =
        RateCardCorrection(
            id = record.id,
            visitId = VisitId(record.visitId),
            previous = record.previousCardId?.let { NamedCard(RateCardId(it), checkNotNull(record.previousCardName)) },
            previousReference = record.previousReference,
            previousTotal = Paise(record.previousTotalPaise),
            corrected = record.cardId?.let { NamedCard(RateCardId(it), checkNotNull(record.cardName)) },
            total = Paise(record.totalPaise),
            reason = record.reason,
            correctedBy = UserId(record.correctedBy),
            correctedAt = record.correctedAt.toInstant(),
        )
}
