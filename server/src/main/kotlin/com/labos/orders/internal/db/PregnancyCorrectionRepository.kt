package com.labos.orders.internal.db

import com.labos.orders.VisitId
import com.labos.orders.internal.db.jooq.Tables.PREGNANCY_CORRECTION
import com.labos.orders.internal.db.jooq.tables.records.PregnancyCorrectionRecord
import com.labos.orders.internal.domain.PregnancyCorrection
import com.labos.orders.internal.domain.PregnancyRecord
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** The corrections of what the current lab's visits record of a pregnancy (ADR-110). Row-level security limits every query to that lab. */
@Repository
internal class PregnancyCorrectionRepository(
    private val dsl: DSLContext,
) {
    fun insert(correction: PregnancyCorrection) {
        dsl
            .insertInto(PREGNANCY_CORRECTION)
            .set(PREGNANCY_CORRECTION.ID, correction.id)
            .set(PREGNANCY_CORRECTION.TENANT_ID, TenantContext.current().value)
            .set(PREGNANCY_CORRECTION.VISIT_ID, correction.visitId.value)
            .set(PREGNANCY_CORRECTION.PREVIOUS_PREGNANT, correction.previous.pregnant)
            .set(PREGNANCY_CORRECTION.PREVIOUS_GESTATION_WEEKS, correction.previous.weeks?.toShort())
            .set(PREGNANCY_CORRECTION.PREGNANT, correction.corrected.pregnant)
            .set(PREGNANCY_CORRECTION.GESTATION_WEEKS, correction.corrected.weeks?.toShort())
            .set(PREGNANCY_CORRECTION.REASON, correction.reason)
            .set(PREGNANCY_CORRECTION.CORRECTED_BY, correction.correctedBy.value)
            .set(PREGNANCY_CORRECTION.CORRECTED_AT, correction.correctedAt.atUtc())
            .execute()
    }

    /** [visit]'s corrections, the first first. */
    fun ofVisit(visit: VisitId): List<PregnancyCorrection> =
        dsl
            .selectFrom(PREGNANCY_CORRECTION)
            .where(PREGNANCY_CORRECTION.VISIT_ID.eq(visit.value))
            .orderBy(PREGNANCY_CORRECTION.CORRECTED_AT, PREGNANCY_CORRECTION.ID)
            .fetch(::toCorrection)

    /** What each of [visits] that was corrected says now. */
    fun latest(visits: Collection<UUID>): Map<UUID, PregnancyRecord> =
        if (visits.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .selectDistinct(PREGNANCY_CORRECTION.asterisk())
                .on(PREGNANCY_CORRECTION.VISIT_ID)
                .from(PREGNANCY_CORRECTION)
                .where(PREGNANCY_CORRECTION.VISIT_ID.`in`(visits))
                .orderBy(PREGNANCY_CORRECTION.VISIT_ID, PREGNANCY_CORRECTION.CORRECTED_AT.desc(), PREGNANCY_CORRECTION.ID.desc())
                .fetchInto(PREGNANCY_CORRECTION)
                .associate { it.visitId to PregnancyRecord(it.pregnant, it.gestationWeeks?.toInt()) }
        }

    private fun toCorrection(record: PregnancyCorrectionRecord): PregnancyCorrection =
        PregnancyCorrection(
            id = record.id,
            visitId = VisitId(record.visitId),
            previous = PregnancyRecord(record.previousPregnant, record.previousGestationWeeks?.toInt()),
            corrected = PregnancyRecord(record.pregnant, record.gestationWeeks?.toInt()),
            reason = record.reason,
            correctedBy = UserId(record.correctedBy),
            correctedAt = record.correctedAt.toInstant(),
        )
}
