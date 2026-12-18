package com.labos.analytics.internal.db

import com.labos.analytics.internal.db.views.catalog.Tables.RPT_TEST_VERSION
import com.labos.analytics.internal.db.views.orders.Tables.RPT_VISIT
import com.labos.analytics.internal.db.views.reporting.Tables.RPT_REPORT_VERSION
import com.labos.analytics.internal.db.views.results.Tables.RPT_TEST_RESULT
import com.labos.analytics.internal.domain.MisPeriod
import com.labos.analytics.internal.domain.Priority
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.Field
import org.jooq.Table
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType
import java.time.OffsetDateTime

/** The SQL the TAT board and MIS share (ADR-086). */
internal object TurnaroundSql {
    /**
     * Whether a version of the report authorises the test result: it is of the test's visit and was
     * signed at or after the test was validated. A version's signing time is in whole seconds, as the
     * signature carries it, so the validation is taken to the second.
     */
    fun authorises(): Condition =
        RPT_REPORT_VERSION.VISIT_ID
            .eq(RPT_TEST_RESULT.VISIT_ID)
            .and(
                RPT_REPORT_VERSION.SIGNED_AT.ge(
                    DSL.field("date_trunc('second', {0})", SQLDataType.TIMESTAMPWITHTIMEZONE, RPT_TEST_RESULT.VALIDATED_AT),
                ),
            )

    /** The hours a test has: its version's urgent target for an urgent visit when it has one, its routine target otherwise. */
    fun targetHours(): Field<Int> =
        DSL
            .`when`(
                RPT_VISIT.PRIORITY.eq(Priority.URGENT.code).and(RPT_TEST_VERSION.TAT_URGENT_HOURS.isNotNull),
                RPT_TEST_VERSION.TAT_URGENT_HOURS,
            ).otherwise(RPT_TEST_VERSION.TAT_ROUTINE_HOURS)

    /** [time] plus [hours] hours. */
    fun plusHours(
        time: Field<OffsetDateTime>,
        hours: Field<Int>,
    ): Field<OffsetDateTime> = DSL.field("{0} + make_interval(hours => {1})", SQLDataType.TIMESTAMPWITHTIMEZONE, time, hours)

    /** The minutes from [from] to [until], with their fraction. */
    fun minutes(
        from: Field<OffsetDateTime>,
        until: Field<OffsetDateTime>,
    ): Field<Double> = DSL.field("extract(epoch from {1} - {0}) / 60", SQLDataType.DOUBLE, from, until)

    /** Whether [time] falls in [period]. */
    fun within(
        time: Field<OffsetDateTime>,
        period: MisPeriod,
    ): Condition = time.ge(period.start.atUtc()).and(time.lt(period.end.atUtc()))

    /** [table]'s column of [field]: one it was selected with. */
    fun <T> column(
        table: Table<*>,
        field: Field<T>,
    ): Field<T> = requireNotNull(table.field(field)) { "${table.name} has no column ${field.name}" }
}
