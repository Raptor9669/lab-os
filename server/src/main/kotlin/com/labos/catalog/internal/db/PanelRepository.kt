package com.labos.catalog.internal.db

import com.labos.catalog.internal.db.jooq.Tables.PANEL
import com.labos.catalog.internal.db.jooq.tables.records.PanelRecord
import com.labos.catalog.internal.domain.LabPanel
import com.labos.catalog.internal.domain.TestSetStatus
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.impl.DSL.noCondition
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's panels (ADR-113). */
@Repository
internal class PanelRepository(
    private val dsl: DSLContext,
) {
    /** Every panel of the lab, or those with [status], by code. */
    fun findAll(status: TestSetStatus? = null): List<LabPanel> =
        dsl
            .selectFrom(PANEL)
            .where(if (status == null) noCondition() else PANEL.STATUS.eq(status.code))
            .orderBy(PANEL.CODE)
            .fetch(::toPanel)

    fun find(id: UUID): LabPanel? = dsl.selectFrom(PANEL).where(PANEL.ID.eq(id)).fetchOne(::toPanel)

    /** Adds [labPanel], unless the lab has a panel with its code: then it returns false. */
    fun insert(
        labPanel: LabPanel,
        by: UUID?,
    ): Boolean =
        dsl
            .insertInto(PANEL)
            .set(PANEL.ID, labPanel.id)
            .set(PANEL.TENANT_ID, TenantContext.current().value)
            .set(PANEL.CODE, labPanel.code)
            .set(PANEL.NAME, labPanel.name)
            .set(PANEL.TEST_IDS, labPanel.tests.toTypedArray())
            .set(PANEL.STATUS, labPanel.status.code)
            .set(PANEL.VERSION, labPanel.version)
            .set(PANEL.CREATED_AT, labPanel.createdAt.atUtc())
            .set(PANEL.CREATED_BY, by)
            .set(PANEL.UPDATED_AT, labPanel.updatedAt.atUtc())
            .set(PANEL.UPDATED_BY, by)
            .onConflictDoNothing()
            .execute() == 1

    /** Saves [labPanel]'s name, tests and status, if it is still at [expectedVersion]. */
    fun update(
        labPanel: LabPanel,
        expectedVersion: Int,
        at: Instant,
        by: UUID?,
    ): Boolean =
        dsl
            .update(PANEL)
            .set(PANEL.NAME, labPanel.name)
            .set(PANEL.TEST_IDS, labPanel.tests.toTypedArray())
            .set(PANEL.STATUS, labPanel.status.code)
            .set(PANEL.VERSION, labPanel.version)
            .set(PANEL.UPDATED_AT, at.atUtc())
            .set(PANEL.UPDATED_BY, by)
            .where(PANEL.ID.eq(labPanel.id), PANEL.VERSION.eq(expectedVersion))
            .execute() == 1

    private fun toPanel(record: PanelRecord): LabPanel =
        LabPanel(
            id = record.id,
            code = record.code,
            name = record.name,
            tests = record.testIds.map { checkNotNull(it) { "A panel lists tests" } },
            status = TestSetStatus.fromCode(record.status),
            version = record.version,
            createdAt = record.createdAt.toInstant(),
            updatedAt = record.updatedAt.toInstant(),
        )
}
