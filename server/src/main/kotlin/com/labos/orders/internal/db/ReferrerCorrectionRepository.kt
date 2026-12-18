package com.labos.orders.internal.db

import com.labos.identity.PractitionerId
import com.labos.identity.ReferringPractitioner
import com.labos.orders.VisitId
import com.labos.orders.internal.db.jooq.Tables.REFERRER_CORRECTION
import com.labos.orders.internal.db.jooq.tables.records.ReferrerCorrectionRecord
import com.labos.orders.internal.domain.ReferrerCorrection
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** The corrections of the current lab's visits' referring doctors (ADR-074). Row-level security limits every query to that lab. */
@Repository
internal class ReferrerCorrectionRepository(
    private val dsl: DSLContext,
) {
    fun insert(correction: ReferrerCorrection) {
        dsl
            .insertInto(REFERRER_CORRECTION)
            .set(REFERRER_CORRECTION.ID, correction.id)
            .set(REFERRER_CORRECTION.TENANT_ID, TenantContext.current().value)
            .set(REFERRER_CORRECTION.VISIT_ID, correction.visitId.value)
            .set(REFERRER_CORRECTION.PREVIOUS_PRACTITIONER_ID, correction.previous?.id?.value)
            .set(REFERRER_CORRECTION.PREVIOUS_NAME, correction.previous?.fullName)
            .set(REFERRER_CORRECTION.PREVIOUS_QUALIFICATION, correction.previous?.qualification)
            .set(REFERRER_CORRECTION.PRACTITIONER_ID, correction.corrected?.id?.value)
            .set(REFERRER_CORRECTION.NAME, correction.corrected?.fullName)
            .set(REFERRER_CORRECTION.QUALIFICATION, correction.corrected?.qualification)
            .set(REFERRER_CORRECTION.REASON, correction.reason)
            .set(REFERRER_CORRECTION.CORRECTED_BY, correction.correctedBy.value)
            .set(REFERRER_CORRECTION.CORRECTED_AT, correction.correctedAt.atUtc())
            .execute()
    }

    /** [visit]'s corrections, the first first. */
    fun ofVisit(visit: VisitId): List<ReferrerCorrection> =
        dsl
            .selectFrom(REFERRER_CORRECTION)
            .where(REFERRER_CORRECTION.VISIT_ID.eq(visit.value))
            .orderBy(REFERRER_CORRECTION.CORRECTED_AT, REFERRER_CORRECTION.ID)
            .fetch(::toCorrection)

    private fun toCorrection(record: ReferrerCorrectionRecord): ReferrerCorrection =
        ReferrerCorrection(
            id = record.id,
            visitId = VisitId(record.visitId),
            previous = practitioner(record.previousPractitionerId, record.previousName, record.previousQualification),
            corrected = practitioner(record.practitionerId, record.name, record.qualification),
            reason = record.reason,
            correctedBy = UserId(record.correctedBy),
            correctedAt = record.correctedAt.toInstant(),
        )

    private fun practitioner(
        id: UUID?,
        name: String?,
        qualification: String?,
    ): ReferringPractitioner? = id?.let { ReferringPractitioner(PractitionerId(it), checkNotNull(name), qualification) }
}
