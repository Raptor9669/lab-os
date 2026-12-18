package com.labos.quality.internal.db

import com.labos.catalog.TestId
import com.labos.platform.Ids
import com.labos.platform.SiteId
import com.labos.platform.StoredFile
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.quality.internal.db.jooq.Tables.ACCREDITATION
import com.labos.quality.internal.db.jooq.Tables.ACCREDITATION_SCOPE
import com.labos.quality.internal.db.jooq.tables.records.AccreditationRecord
import com.labos.quality.internal.db.jooq.tables.records.AccreditationScopeRecord
import com.labos.quality.internal.domain.Accreditation
import com.labos.quality.internal.domain.ScopeEntry
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's NABL accreditations and their scopes (ADR-084). */
@Repository
internal class AccreditationRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        accreditation: Accreditation,
        by: UserId,
    ) {
        val at = accreditation.updatedAt.atUtc()
        dsl
            .insertInto(ACCREDITATION)
            .set(ACCREDITATION.ID, accreditation.id)
            .set(ACCREDITATION.TENANT_ID, TenantContext.current().value)
            .set(ACCREDITATION.SITE_ID, accreditation.siteId.value)
            .set(ACCREDITATION.CERTIFICATE_NUMBER, accreditation.certificateNumber)
            .set(ACCREDITATION.VALID_FROM, accreditation.validFrom)
            .set(ACCREDITATION.VALID_UNTIL, accreditation.validUntil)
            .set(ACCREDITATION.CREATED_AT, at)
            .set(ACCREDITATION.CREATED_BY, by.value)
            .set(ACCREDITATION.UPDATED_AT, at)
            .set(ACCREDITATION.UPDATED_BY, by.value)
            .set(ACCREDITATION.VERSION, accreditation.version)
            .execute()
    }

    fun existsFor(site: SiteId): Boolean = dsl.fetchExists(ACCREDITATION, ACCREDITATION.SITE_ID.eq(site.value))

    fun find(id: UUID): Accreditation? = dsl.selectFrom(ACCREDITATION).where(ACCREDITATION.ID.eq(id)).fetchOne(::toAccreditation)

    fun lock(id: UUID): Accreditation? =
        dsl.selectFrom(ACCREDITATION).where(ACCREDITATION.ID.eq(id)).forUpdate().fetchOne(::toAccreditation)

    fun ofSite(site: SiteId): Accreditation? =
        dsl.selectFrom(ACCREDITATION).where(ACCREDITATION.SITE_ID.eq(site.value)).fetchOne(::toAccreditation)

    fun all(): List<Accreditation> = dsl.selectFrom(ACCREDITATION).orderBy(ACCREDITATION.CREATED_AT).fetch(::toAccreditation)

    /** Writes [accreditation]'s certificate, dates, symbol and suspension as changed at [at] by [by], at its next version. */
    fun update(
        accreditation: Accreditation,
        at: Instant,
        by: UserId,
    ) {
        dsl
            .update(ACCREDITATION)
            .set(ACCREDITATION.CERTIFICATE_NUMBER, accreditation.certificateNumber)
            .set(ACCREDITATION.VALID_FROM, accreditation.validFrom)
            .set(ACCREDITATION.VALID_UNTIL, accreditation.validUntil)
            .set(ACCREDITATION.SYMBOL_FILE, accreditation.symbol?.file?.key)
            .set(ACCREDITATION.SYMBOL_SHA256, accreditation.symbol?.sha256)
            .set(ACCREDITATION.SUSPENDED_AT, accreditation.suspension?.at?.atUtc())
            .set(ACCREDITATION.SUSPENDED_BY, accreditation.suspension?.by?.value)
            .set(ACCREDITATION.SUSPENSION_REASON, accreditation.suspension?.reason)
            .set(ACCREDITATION.UPDATED_AT, at.atUtc())
            .set(ACCREDITATION.UPDATED_BY, by.value)
            .set(ACCREDITATION.VERSION, accreditation.version + 1)
            .where(ACCREDITATION.ID.eq(accreditation.id))
            .execute()
    }

    /** The tests in [accreditation]'s scope now. */
    fun scope(accreditation: UUID): Set<TestId> =
        dsl
            .select(ACCREDITATION_SCOPE.TEST_ID)
            .from(ACCREDITATION_SCOPE)
            .where(ACCREDITATION_SCOPE.ACCREDITATION_ID.eq(accreditation), ACCREDITATION_SCOPE.REMOVED_AT.isNull)
            .fetch { TestId(it.value1()) }
            .toSet()

    /** Every test ever in each of [accreditations]' scopes, with when it was added and removed, oldest first. */
    fun history(accreditations: Collection<UUID>): Map<UUID, List<ScopeEntry>> =
        dsl
            .selectFrom(ACCREDITATION_SCOPE)
            .where(ACCREDITATION_SCOPE.ACCREDITATION_ID.`in`(accreditations))
            .orderBy(ACCREDITATION_SCOPE.ADDED_AT, ACCREDITATION_SCOPE.TEST_ID)
            .fetch()
            .groupBy({ it.accreditationId }, ::toScopeEntry)

    /** Makes [accreditation]'s scope [tests], adding and removing tests at [at] by [by]; the history stays. */
    fun setScope(
        accreditation: UUID,
        tests: Set<TestId>,
        at: Instant,
        by: UserId,
    ) {
        val current = scope(accreditation)
        val removed = current - tests
        if (removed.isNotEmpty()) {
            dsl
                .update(ACCREDITATION_SCOPE)
                .set(ACCREDITATION_SCOPE.REMOVED_AT, at.atUtc())
                .set(ACCREDITATION_SCOPE.REMOVED_BY, by.value)
                .where(
                    ACCREDITATION_SCOPE.ACCREDITATION_ID.eq(accreditation),
                    ACCREDITATION_SCOPE.TEST_ID.`in`(removed.map { it.value }),
                    ACCREDITATION_SCOPE.REMOVED_AT.isNull,
                ).execute()
        }
        val tenant = TenantContext.current().value
        val inserts =
            (tests - current).map { test ->
                dsl
                    .insertInto(ACCREDITATION_SCOPE)
                    .set(ACCREDITATION_SCOPE.ID, Ids.new())
                    .set(ACCREDITATION_SCOPE.TENANT_ID, tenant)
                    .set(ACCREDITATION_SCOPE.ACCREDITATION_ID, accreditation)
                    .set(ACCREDITATION_SCOPE.TEST_ID, test.value)
                    .set(ACCREDITATION_SCOPE.ADDED_AT, at.atUtc())
                    .set(ACCREDITATION_SCOPE.ADDED_BY, by.value)
            }
        if (inserts.isNotEmpty()) dsl.batch(inserts).execute()
    }

    private fun toAccreditation(record: AccreditationRecord): Accreditation =
        Accreditation(
            id = record.id,
            siteId = SiteId(record.siteId),
            certificateNumber = record.certificateNumber,
            validFrom = record.validFrom,
            validUntil = record.validUntil,
            symbol =
                record.symbolFile?.let { file ->
                    Accreditation.Symbol(StoredFile(file), checkNotNull(record.symbolSha256) { "A stored symbol has its SHA-256" })
                },
            suspension =
                record.suspendedAt?.let { at ->
                    Accreditation.Suspension(
                        at = at.toInstant(),
                        by = UserId(checkNotNull(record.suspendedBy) { "A suspension has who suspended it" }),
                        reason = checkNotNull(record.suspensionReason) { "A suspension has its reason" },
                    )
                },
            updatedAt = record.updatedAt.toInstant(),
            version = record.version,
        )

    private fun toScopeEntry(record: AccreditationScopeRecord): ScopeEntry =
        ScopeEntry(
            testId = TestId(record.testId),
            addedAt = record.addedAt.toInstant(),
            addedBy = UserId(record.addedBy),
            removedAt = record.removedAt?.toInstant(),
            removedBy = record.removedBy?.let(::UserId),
        )
}
