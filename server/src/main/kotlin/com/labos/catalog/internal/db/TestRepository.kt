package com.labos.catalog.internal.db

import com.labos.catalog.CollectionTiming
import com.labos.catalog.OrderableTest
import com.labos.catalog.SampleStability
import com.labos.catalog.SampleTemperature
import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.catalog.Tube
import com.labos.catalog.internal.db.jooq.Tables.TEST
import com.labos.catalog.internal.db.jooq.Tables.TEST_VERSION
import com.labos.catalog.internal.db.jooq.tables.records.TestVersionRecord
import com.labos.catalog.internal.domain.LabTest
import com.labos.catalog.internal.domain.ReportComment
import com.labos.catalog.internal.domain.TestContent
import com.labos.catalog.internal.domain.TestListing
import com.labos.catalog.internal.domain.TestRecord
import com.labos.catalog.internal.domain.TestVersion
import com.labos.catalog.internal.domain.TestVersionStatus
import com.labos.catalog.internal.domain.TestVersionSummary
import com.labos.platform.Department
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's tests and their versions (ADR-037). */
@Repository
internal class TestRepository(
    private val dsl: DSLContext,
) {
    /** Adds [test]; false when the lab has a test with its code already, so nothing was added. */
    fun insert(
        test: LabTest,
        by: UUID?,
    ): Boolean =
        dsl
            .insertInto(TEST)
            .set(TEST.ID, test.id)
            .set(TEST.TENANT_ID, TenantContext.current().value)
            .set(TEST.CODE, test.code)
            .set(TEST.VERSION, test.version)
            .set(TEST.CREATED_AT, test.createdAt.atUtc())
            .set(TEST.CREATED_BY, by)
            .set(TEST.UPDATED_AT, test.createdAt.atUtc())
            .set(TEST.UPDATED_BY, by)
            .onConflictDoNothing()
            .execute() == 1

    fun find(id: UUID): LabTest? =
        dsl.selectFrom(TEST).where(TEST.ID.eq(id)).fetchOne {
            LabTest(it.id, it.code, it.version, it.createdAt.toInstant(), it.retiredAt?.toInstant())
        }

    /**
     * Moves test [id] on from version [expected], before a change to it. It holds the test's row
     * until the transaction ends, so changes to one test happen one at a time. False when someone
     * changed the test meanwhile, so nothing was moved.
     */
    fun advance(
        id: UUID,
        expected: Int,
        at: Instant,
        by: UUID?,
    ): Boolean =
        dsl
            .update(TEST)
            .set(TEST.VERSION, expected + 1)
            .set(TEST.UPDATED_AT, at.atUtc())
            .set(TEST.UPDATED_BY, by)
            .where(TEST.ID.eq(id), TEST.VERSION.eq(expected))
            .execute() == 1

    /** Retires test [id] at [at], or brings it back when [at] is null. */
    fun setRetired(
        id: UUID,
        at: Instant?,
        by: UUID?,
    ) {
        dsl
            .update(TEST)
            .set(TEST.RETIRED_AT, at?.atUtc())
            .set(TEST.RETIRED_BY, by.takeIf { at != null })
            .where(TEST.ID.eq(id))
            .execute()
    }

    fun insertVersion(
        version: TestVersion,
        by: UUID?,
    ) {
        dsl
            .insertInto(TEST_VERSION)
            .set(TEST_VERSION.ID, version.id)
            .set(TEST_VERSION.TENANT_ID, TenantContext.current().value)
            .set(TEST_VERSION.TEST_ID, version.testId)
            .set(TEST_VERSION.NUMBER, version.number)
            .set(state(version))
            .set(TEST_VERSION.CREATED_AT, version.updatedAt.atUtc())
            .set(TEST_VERSION.CREATED_BY, by)
            .execute()
    }

    /** Stores [version], an open version changed after its test was [advance]d. */
    fun updateVersion(version: TestVersion) {
        dsl.update(TEST_VERSION).set(state(version)).where(TEST_VERSION.ID.eq(version.id)).execute()
    }

    /** [test]'s open version, a draft or a rejected one, if it has one. */
    fun openVersion(test: UUID): TestVersion? =
        dsl
            .selectFrom(TEST_VERSION)
            .where(TEST_VERSION.TEST_ID.eq(test), TEST_VERSION.STATUS.ne(TestVersionStatus.APPROVED.code))
            .fetchOne(::toVersion)

    /** Whether any test in use has an active version. */
    fun anyActive(): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(TEST)
                .join(TEST_VERSION)
                .on(TEST_VERSION.TEST_ID.eq(TEST.ID), TEST_VERSION.STATUS.eq(TestVersionStatus.APPROVED.code))
                .where(TEST.RETIRED_AT.isNull),
        )

    /** [test]'s active version: the latest approved one. */
    fun activeVersion(test: UUID): TestVersion? =
        dsl
            .selectFrom(TEST_VERSION)
            .where(TEST_VERSION.TEST_ID.eq(test), TEST_VERSION.STATUS.eq(TestVersionStatus.APPROVED.code))
            .orderBy(TEST_VERSION.NUMBER.desc())
            .limit(1)
            .fetchOne(::toVersion)

    fun version(
        test: UUID,
        number: Int,
    ): TestVersion? =
        dsl
            .selectFrom(TEST_VERSION)
            .where(TEST_VERSION.TEST_ID.eq(test), TEST_VERSION.NUMBER.eq(number))
            .fetchOne(::toVersion)

    /** The number the next version of [test] takes. */
    fun nextNumber(test: UUID): Int =
        (dsl.select(DSL.max(TEST_VERSION.NUMBER)).from(TEST_VERSION).where(TEST_VERSION.TEST_ID.eq(test)).fetchOne()?.value1() ?: 0) + 1

    /** [id] as staff see it, or null when the lab has no such test. */
    fun record(id: UUID): TestRecord? {
        val test = find(id) ?: return null
        val versions =
            dsl
                .select(TEST_VERSION.NUMBER, TEST_VERSION.STATUS, TEST_VERSION.REVIEWED_AT)
                .from(TEST_VERSION)
                .where(TEST_VERSION.TEST_ID.eq(id))
                .orderBy(TEST_VERSION.NUMBER.desc())
                .fetch { (number, status, reviewedAt) ->
                    val parsed = TestVersionStatus.fromCode(status)
                    TestVersionSummary(number, parsed, reviewedAt?.toInstant()?.takeIf { parsed == TestVersionStatus.APPROVED })
                }
        return TestRecord(test, activeVersion(id), openVersion(id), versions)
    }

    /** The code of each of [ids] the lab has. */
    fun codes(ids: Collection<UUID>): Map<UUID, String> =
        dsl.select(TEST.ID, TEST.CODE).from(TEST).where(TEST.ID.`in`(ids)).fetchMap(TEST.ID, TEST.CODE)

    /**
     * The active version of every test that has one or, given [ids], of those tests; by code. Retired tests
     * are left out unless [retiredToo].
     */
    fun activeVersions(
        ids: Collection<UUID>? = null,
        retiredToo: Boolean = false,
    ): List<OrderableTest> =
        dsl
            .select(TEST.ID, TEST.CODE, TEST_VERSION.ID, TEST_VERSION.NUMBER, TEST_VERSION.NAME)
            .select(TEST_VERSION.PREPARATION, TEST_VERSION.COLLECTION_MOMENT, TEST_VERSION.COLLECTION_MINUTES)
            .distinctOn(TEST.ID)
            .from(TEST)
            .join(TEST_VERSION)
            .on(TEST_VERSION.TEST_ID.eq(TEST.ID), TEST_VERSION.STATUS.eq(TestVersionStatus.APPROVED.code))
            .where(
                if (ids == null) DSL.noCondition() else TEST.ID.`in`(ids),
                if (retiredToo) DSL.noCondition() else TEST.RETIRED_AT.isNull,
            )
            .orderBy(TEST.ID, TEST_VERSION.NUMBER.desc())
            .fetch { row ->
                OrderableTest(
                    id = TestId(row[TEST.ID]),
                    code = row[TEST.CODE],
                    name = row[TEST_VERSION.NAME],
                    versionId = TestVersionId(row[TEST_VERSION.ID]),
                    versionNumber = row[TEST_VERSION.NUMBER],
                    preparation = row[TEST_VERSION.PREPARATION],
                    timing = CollectionTiming.stored(row[TEST_VERSION.COLLECTION_MOMENT], row[TEST_VERSION.COLLECTION_MINUTES]),
                )
            }.sortedBy { it.code }

    /** Each of [versions] the lab has, active or not, with its test's code. */
    fun versions(versions: Collection<UUID>): List<Pair<String, TestVersion>> =
        dsl
            .select(TEST.CODE, TEST_VERSION.asterisk())
            .from(TEST_VERSION)
            .join(TEST)
            .on(TEST.ID.eq(TEST_VERSION.TEST_ID))
            .where(TEST_VERSION.ID.`in`(versions))
            .fetch { row -> row[TEST.CODE] to toVersion(row.into(TEST_VERSION)) }

    /** The tube of each of [versions] the lab has. */
    fun tubes(versions: Collection<UUID>): Map<TestVersionId, Tube> =
        dsl
            .select(TEST_VERSION.ID, TEST_VERSION.TUBE)
            .from(TEST_VERSION)
            .where(TEST_VERSION.ID.`in`(versions))
            .fetch { (id, tube) -> TestVersionId(id) to checkNotNull(Tube.fromCode(tube)) }
            .toMap()

    /** When the sample of each of [versions] is taken, for those where it matters. */
    fun timings(versions: Collection<UUID>): Map<TestVersionId, CollectionTiming> =
        dsl
            .select(TEST_VERSION.ID, TEST_VERSION.COLLECTION_MOMENT, TEST_VERSION.COLLECTION_MINUTES)
            .from(TEST_VERSION)
            .where(TEST_VERSION.ID.`in`(versions), TEST_VERSION.COLLECTION_MOMENT.isNotNull)
            .fetch { (id, moment, minutes) -> TestVersionId(id) to checkNotNull(CollectionTiming.stored(moment, minutes)) }
            .toMap()

    /** What the patient does before the sample of each of [versions], for those that ask something. */
    fun preparations(versions: Collection<UUID>): Map<TestVersionId, String> =
        dsl
            .select(TEST_VERSION.ID, TEST_VERSION.PREPARATION)
            .from(TEST_VERSION)
            .where(TEST_VERSION.ID.`in`(versions), TEST_VERSION.PREPARATION.isNotNull)
            .fetch { (id, preparation) -> TestVersionId(id) to checkNotNull(preparation) }
            .toMap()

    /** The stability limits of each of [versions] that has them. */
    fun stability(versions: Collection<UUID>): Map<TestVersionId, SampleStability> =
        dsl
            .selectFrom(TEST_VERSION)
            .where(TEST_VERSION.ID.`in`(versions), TEST_VERSION.STABILITY_SOURCE.isNotNull)
            .fetch()
            .associate { TestVersionId(it.id) to checkNotNull(stabilityOf(it)) }

    /** Every test of the lab or, given [ids], those tests; by code, each named by its active version or else its draft. */
    fun listing(ids: Collection<UUID>? = null): List<TestListing> {
        if (ids != null && ids.isEmpty()) return emptyList()
        val active = TEST_VERSION.`as`("active")
        val open = TEST_VERSION.`as`("open")
        val latestApproved =
            DSL
                .select(DSL.max(TEST_VERSION.NUMBER))
                .from(TEST_VERSION)
                .where(TEST_VERSION.TEST_ID.eq(TEST.ID), TEST_VERSION.STATUS.eq(TestVersionStatus.APPROVED.code))
        return dsl
            .select(TEST.ID, TEST.CODE, TEST.RETIRED_AT, active.NAME, active.NUMBER, open.NAME, open.STATUS)
            .from(TEST)
            .leftJoin(active)
            .on(active.TEST_ID.eq(TEST.ID), active.NUMBER.eq(DSL.field(latestApproved)))
            .leftJoin(open)
            .on(open.TEST_ID.eq(TEST.ID), open.STATUS.ne(TestVersionStatus.APPROVED.code))
            .where(if (ids == null) DSL.noCondition() else TEST.ID.`in`(ids))
            .orderBy(TEST.CODE)
            .fetch { row ->
                TestListing(
                    id = row[TEST.ID],
                    code = row[TEST.CODE],
                    name = checkNotNull(row[active.NAME] ?: row[open.NAME]) { "A test has a version" },
                    activeVersion = row[active.NUMBER],
                    draftStatus = row[open.STATUS]?.let(TestVersionStatus::fromCode),
                    retired = row[TEST.RETIRED_AT] != null,
                )
            }
    }

    private fun state(version: TestVersion): Map<*, *> {
        val content = version.content
        return mapOf(
            TEST_VERSION.STATUS to version.status.code,
            TEST_VERSION.NAME to content.name,
            TEST_VERSION.DEPARTMENT to content.department?.code,
            TEST_VERSION.METHOD to content.method,
            TEST_VERSION.TUBE to content.tube.code,
            TEST_VERSION.TAT_ROUTINE_HOURS to content.routineHours,
            TEST_VERSION.TAT_URGENT_HOURS to content.urgentHours,
            TEST_VERSION.PREPARATION to content.preparation,
            TEST_VERSION.PARAMETERS to JSONB.valueOf(TestJson.write(content.parameters)),
            TEST_VERSION.SENSITIVE to content.sensitive,
            TEST_VERSION.STABILITY_ROOM_HOURS to content.stability?.hours?.get(SampleTemperature.ROOM),
            TEST_VERSION.STABILITY_FRIDGE_HOURS to content.stability?.hours?.get(SampleTemperature.FRIDGE),
            TEST_VERSION.STABILITY_FROZEN_HOURS to content.stability?.hours?.get(SampleTemperature.FROZEN),
            TEST_VERSION.STABILITY_SOURCE to content.stability?.source,
            TEST_VERSION.COLLECTION_MOMENT to content.timing?.moment?.code,
            TEST_VERSION.COLLECTION_MINUTES to content.timing?.minutesAfter,
            TEST_VERSION.REPORT_COMMENT to content.reportComment?.text,
            TEST_VERSION.REPORT_COMMENT_SOURCE to content.reportComment?.source,
            TEST_VERSION.UPDATED_AT to version.updatedAt.atUtc(),
            TEST_VERSION.UPDATED_BY to version.updatedBy,
            TEST_VERSION.REVIEWED_AT to version.reviewedAt?.atUtc(),
            TEST_VERSION.REVIEWED_BY to version.reviewedBy,
            TEST_VERSION.REVIEW_NOTE to version.reviewNote,
            TEST_VERSION.RANGE_GAPS_REASON to version.rangeGapsReason,
        )
    }

    private fun stabilityOf(record: TestVersionRecord): SampleStability? =
        record.stabilitySource?.let { source ->
            SampleStability(
                listOfNotNull(
                    record.stabilityRoomHours?.let { SampleTemperature.ROOM to it },
                    record.stabilityFridgeHours?.let { SampleTemperature.FRIDGE to it },
                    record.stabilityFrozenHours?.let { SampleTemperature.FROZEN to it },
                ).toMap(),
                source,
            )
        }

    private fun toVersion(record: TestVersionRecord): TestVersion =
        TestVersion(
            id = record.id,
            testId = record.testId,
            number = record.number,
            status = TestVersionStatus.fromCode(record.status),
            content =
                TestContent(
                    name = record.name,
                    department = record.department?.let { checkNotNull(Department.fromCode(it)) },
                    method = record.method,
                    tube = checkNotNull(Tube.fromCode(record.tube)),
                    routineHours = record.tatRoutineHours,
                    urgentHours = record.tatUrgentHours,
                    preparation = record.preparation,
                    parameters = TestJson.read(record.parameters.data()),
                    sensitive = record.sensitive,
                    stability = stabilityOf(record),
                    timing = CollectionTiming.stored(record.collectionMoment, record.collectionMinutes),
                    reportComment = record.reportComment?.let { ReportComment(it, checkNotNull(record.reportCommentSource)) },
                ),
            updatedAt = record.updatedAt.toInstant(),
            updatedBy = record.updatedBy,
            reviewedAt = record.reviewedAt?.toInstant(),
            reviewedBy = record.reviewedBy,
            reviewNote = record.reviewNote,
            rangeGapsReason = record.rangeGapsReason,
        )
}
