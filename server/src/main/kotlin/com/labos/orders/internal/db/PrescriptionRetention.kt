package com.labos.orders.internal.db

import com.labos.orders.internal.db.jooq.Tables.PRESCRIPTION
import com.labos.orders.internal.db.jooq.Tables.VISIT
import com.labos.platform.RetainedRecord
import com.labos.platform.RetentionSource
import com.labos.platform.StoredFile
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** Prescriptions past their period (ADR-115, ADR-058), which is never over before the visit's report's is. */
@Repository
internal class PrescriptionRetention(
    private val dsl: DSLContext,
) : RetentionSource {
    override val kind = "orders.prescriptions"
    override val scheduleKey = "requisitions"

    override fun pastPeriod(
        before: Instant,
        after: UUID?,
        limit: Int,
    ): List<RetainedRecord> =
        dsl
            .select(PRESCRIPTION.ID, VISIT.PATIENT_ID, PRESCRIPTION.VISIT_ID)
            .from(PRESCRIPTION)
            .join(VISIT)
            .on(VISIT.ID.eq(PRESCRIPTION.VISIT_ID))
            .where(PRESCRIPTION.ATTACHED_AT.lt(before.atUtc()))
            .and(after?.let(PRESCRIPTION.ID::gt) ?: DSL.noCondition())
            .orderBy(PRESCRIPTION.ID)
            .limit(limit)
            .fetch { RetainedRecord(it.value1(), it.value2(), it.value3()) }

    override fun delete(ids: Set<UUID>): List<StoredFile> {
        val files =
            dsl
                .select(PRESCRIPTION.FILE_KEY)
                .from(PRESCRIPTION)
                .where(PRESCRIPTION.ID.`in`(ids))
                .fetch { StoredFile(it.value1()) }
        dsl.deleteFrom(PRESCRIPTION).where(PRESCRIPTION.ID.`in`(ids)).execute()
        return files
    }
}
