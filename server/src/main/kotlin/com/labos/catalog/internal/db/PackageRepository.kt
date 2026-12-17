package com.labos.catalog.internal.db

import com.labos.catalog.internal.db.jooq.Tables.PACKAGE
import com.labos.catalog.internal.db.jooq.tables.records.PackageRecord
import com.labos.catalog.internal.domain.LabPackage
import com.labos.catalog.internal.domain.PackageStatus
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's packages (ADR-052). */
@Repository
internal class PackageRepository(
    private val dsl: DSLContext,
) {
    /** Every package of the lab, or those with [status], by code. */
    fun findAll(status: PackageStatus? = null): List<LabPackage> =
        dsl
            .selectFrom(PACKAGE)
            .where(if (status == null) org.jooq.impl.DSL.noCondition() else PACKAGE.STATUS.eq(status.code))
            .orderBy(PACKAGE.CODE)
            .fetch(::toPackage)

    /** Of [ids], the active packages the lab has. */
    fun findActive(ids: Collection<UUID>): List<LabPackage> =
        dsl
            .selectFrom(PACKAGE)
            .where(PACKAGE.ID.`in`(ids), PACKAGE.STATUS.eq(PackageStatus.ACTIVE.code))
            .fetch(::toPackage)

    fun find(id: UUID): LabPackage? = dsl.selectFrom(PACKAGE).where(PACKAGE.ID.eq(id)).fetchOne(::toPackage)

    /** Adds [labPackage], unless the lab has a package with its code: then it returns false. */
    fun insert(
        labPackage: LabPackage,
        by: UUID?,
    ): Boolean =
        dsl
            .insertInto(PACKAGE)
            .set(PACKAGE.ID, labPackage.id)
            .set(PACKAGE.TENANT_ID, TenantContext.current().value)
            .set(PACKAGE.CODE, labPackage.code)
            .set(PACKAGE.NAME, labPackage.name)
            .set(PACKAGE.TEST_IDS, labPackage.tests.toTypedArray())
            .set(PACKAGE.STATUS, labPackage.status.code)
            .set(PACKAGE.VERSION, labPackage.version)
            .set(PACKAGE.CREATED_AT, labPackage.createdAt.atUtc())
            .set(PACKAGE.CREATED_BY, by)
            .set(PACKAGE.UPDATED_AT, labPackage.updatedAt.atUtc())
            .set(PACKAGE.UPDATED_BY, by)
            .onConflictDoNothing()
            .execute() == 1

    /** Saves [labPackage]'s name, tests and status, if it is still at [expectedVersion]. */
    fun update(
        labPackage: LabPackage,
        expectedVersion: Int,
        at: Instant,
        by: UUID?,
    ): Boolean =
        dsl
            .update(PACKAGE)
            .set(PACKAGE.NAME, labPackage.name)
            .set(PACKAGE.TEST_IDS, labPackage.tests.toTypedArray())
            .set(PACKAGE.STATUS, labPackage.status.code)
            .set(PACKAGE.VERSION, labPackage.version)
            .set(PACKAGE.UPDATED_AT, at.atUtc())
            .set(PACKAGE.UPDATED_BY, by)
            .where(PACKAGE.ID.eq(labPackage.id), PACKAGE.VERSION.eq(expectedVersion))
            .execute() == 1

    private fun toPackage(record: PackageRecord): LabPackage =
        LabPackage(
            id = record.id,
            code = record.code,
            name = record.name,
            tests = record.testIds.map { checkNotNull(it) { "A package lists tests" } },
            status = PackageStatus.fromCode(record.status),
            version = record.version,
            createdAt = record.createdAt.toInstant(),
            updatedAt = record.updatedAt.toInstant(),
        )
}
