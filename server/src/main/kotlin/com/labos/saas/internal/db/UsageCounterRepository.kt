package com.labos.saas.internal.db

import com.labos.platform.TenantContext
import com.labos.saas.internal.db.jooq.Tables.USAGE_COUNTER
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.LocalDate

/** The current lab's monthly usage, one row per limit and month. */
@Repository
internal class UsageCounterRepository(
    private val dsl: DSLContext,
) {
    /** Adds one to [meter] for [month], starting the month's count at one. */
    fun increment(
        meter: String,
        month: LocalDate,
    ) {
        dsl
            .insertInto(USAGE_COUNTER)
            .set(USAGE_COUNTER.TENANT_ID, TenantContext.current().value)
            .set(USAGE_COUNTER.METER, meter)
            .set(USAGE_COUNTER.MONTH, month)
            .set(USAGE_COUNTER.QUANTITY, 1L)
            .onConflict(USAGE_COUNTER.TENANT_ID, USAGE_COUNTER.METER, USAGE_COUNTER.MONTH)
            .doUpdate()
            .set(USAGE_COUNTER.QUANTITY, USAGE_COUNTER.QUANTITY.plus(1L))
            .execute()
    }
}
