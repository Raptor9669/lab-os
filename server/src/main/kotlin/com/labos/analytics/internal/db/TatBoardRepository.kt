package com.labos.analytics.internal.db

import com.labos.analytics.internal.db.views.catalog.Tables.RPT_TEST_VERSION
import com.labos.analytics.internal.db.views.orders.Tables.RPT_VISIT
import com.labos.analytics.internal.db.views.reporting.Tables.RPT_REPORT
import com.labos.analytics.internal.db.views.reporting.Tables.RPT_REPORT_VERSION
import com.labos.analytics.internal.db.views.results.Tables.RPT_TEST_RESULT
import com.labos.analytics.internal.domain.Priority
import com.labos.analytics.internal.domain.TatBoardItem
import com.labos.analytics.internal.domain.TatStage
import com.labos.platform.SiteId
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime

/** A site's tests not yet authorised, as the TAT board reads them: the first due, and how many there are. */
internal data class OpenTests(
    val items: List<TatBoardItem>,
    val total: Int,
    val breached: Int,
)

/**
 * The TAT board's tests (ADR-086), from the views results, orders, catalog and reporting publish. A
 * test is open until a version of its visit's report, final or interim, is signed at or after it was
 * validated. Two reads find them by their indexes: tests not yet validated, and validated tests of
 * reports not yet authorised.
 */
@Repository
internal class TatBoardRepository(
    private val dsl: DSLContext,
) {
    /** The site's open tests: the [limit] due first, how many there are, and how many were due before [now]. */
    fun open(
        site: SiteId,
        now: Instant,
        limit: Int,
    ): OpenTests {
        val unvalidated = read(site, RPT_TEST_RESULT.STATUS.`in`(AT_BENCH), now, limit)
        val unsigned =
            read(
                site,
                RPT_TEST_RESULT.STATUS
                    .eq(VALIDATED)
                    .and(
                        RPT_TEST_RESULT.VISIT_ID.`in`(
                            DSL
                                .select(RPT_REPORT.VISIT_ID)
                                .from(RPT_REPORT)
                                .where(RPT_REPORT.SITE_ID.eq(site.value).and(RPT_REPORT.STATUS.`in`(UNSIGNED))),
                        ),
                    ).andNotExists(
                        DSL
                            .selectOne()
                            .from(RPT_REPORT_VERSION)
                            .where(TurnaroundSql.authorises()),
                    ),
                now,
                limit,
            )
        return OpenTests(
            items = (unvalidated.items + unsigned.items).sortedWith(compareBy({ it.dueAt }, { it.testResultId })).take(limit),
            total = unvalidated.total + unsigned.total,
            breached = unvalidated.breached + unsigned.breached,
        )
    }

    private fun read(
        site: SiteId,
        condition: Condition,
        now: Instant,
        limit: Int,
    ): OpenTests {
        val due = due()
        val total = DSL.count().over().`as`("total")
        val breached = DSL.count().filterWhere(due.lt(now.atUtc())).over().`as`("breached")
        val rows =
            dsl
                .select(
                    RPT_TEST_RESULT.ID,
                    RPT_TEST_RESULT.SAMPLE_ID,
                    RPT_VISIT.NUMBER,
                    RPT_TEST_VERSION.CODE,
                    RPT_TEST_VERSION.NAME,
                    RPT_VISIT.PRIORITY,
                    RPT_TEST_RESULT.STATUS,
                    RPT_TEST_RESULT.RECEIVED_AT,
                    due,
                    total,
                    breached,
                ).from(RPT_TEST_RESULT)
                .join(RPT_VISIT)
                .on(RPT_VISIT.ID.eq(RPT_TEST_RESULT.VISIT_ID))
                .join(RPT_TEST_VERSION)
                .on(RPT_TEST_VERSION.ID.eq(RPT_TEST_RESULT.TEST_VERSION_ID))
                .where(RPT_TEST_RESULT.SITE_ID.eq(site.value))
                .and(condition)
                .orderBy(due, RPT_TEST_RESULT.ID)
                .limit(limit)
                .fetch()
        return OpenTests(
            items =
                rows.map { row ->
                    TatBoardItem(
                        testResultId = row[RPT_TEST_RESULT.ID],
                        sampleId = row[RPT_TEST_RESULT.SAMPLE_ID],
                        visitNumber = row[RPT_VISIT.NUMBER],
                        testCode = row[RPT_TEST_VERSION.CODE],
                        testName = row[RPT_TEST_VERSION.NAME],
                        priority = Priority.fromCode(row[RPT_VISIT.PRIORITY]),
                        stage = TatStage.ofStatus(row[RPT_TEST_RESULT.STATUS]),
                        receivedAt = row[RPT_TEST_RESULT.RECEIVED_AT].toInstant(),
                        dueAt = row[due].toInstant(),
                    )
                },
            total = rows.firstOrNull()?.get(total) ?: 0,
            breached = rows.firstOrNull()?.get(breached) ?: 0,
        )
    }

    private companion object {
        const val VALIDATED = "validated"

        /** A test a person still works on: not one cancelled, or whose sample was rejected (ADR-100, ADR-102). */
        val AT_BENCH = listOf("in-process", "to-validate")
        val UNSIGNED = listOf("draft", "ready")

        /** When a test is due: its receipt plus the hours of its target (ADR-086). */
        fun due(): Field<OffsetDateTime> = TurnaroundSql.plusHours(RPT_TEST_RESULT.RECEIVED_AT, TurnaroundSql.targetHours())
    }
}
