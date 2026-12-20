package com.labos.orders.internal.db

import com.labos.catalog.PackageId
import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.identity.PatientId
import com.labos.identity.PractitionerId
import com.labos.identity.ReferringPractitioner
import com.labos.identity.Sex
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.orders.VisitRateCard
import com.labos.orders.internal.db.jooq.Tables.ITEM_CANCELLATION
import com.labos.orders.internal.db.jooq.Tables.ORDER_ITEM
import com.labos.orders.internal.db.jooq.Tables.REFERENCE_LAB
import com.labos.orders.internal.db.jooq.Tables.SEND_OUT
import com.labos.orders.internal.db.jooq.Tables.VISIT
import com.labos.orders.internal.db.jooq.Tables.VISIT_BACK_ENTRY
import com.labos.orders.internal.db.jooq.Tables.VISIT_COUNTER
import com.labos.orders.internal.db.jooq.Tables.VISIT_PACKAGE
import com.labos.orders.internal.db.jooq.tables.records.OrderItemRecord
import com.labos.orders.internal.db.jooq.tables.records.VisitBackEntryRecord
import com.labos.orders.internal.db.jooq.tables.records.VisitPackageRecord
import com.labos.orders.internal.db.jooq.tables.records.VisitRecord
import com.labos.orders.internal.domain.ItemCancellation
import com.labos.orders.internal.domain.OrderItem
import com.labos.orders.internal.domain.OrderItemMove
import com.labos.orders.internal.domain.OrderItemStatus
import com.labos.orders.internal.domain.PatientSnapshot
import com.labos.orders.internal.domain.Priority
import com.labos.orders.internal.domain.Visit
import com.labos.orders.internal.domain.VisitBackEntry
import com.labos.orders.internal.domain.VisitPackage
import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.pricing.RateCardId
import com.labos.pricing.RateCardKind
import org.jooq.Condition
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The current lab's visits and their items, which are only ever added. */
@Repository
internal class VisitRepository(
    private val dsl: DSLContext,
    private val patientCorrections: VisitPatientRepository,
) {
    /**
     * The next visit of [day] at [site], from 1. It locks the site's count for the day until the
     * transaction ends, so no two visits share a number and one rolled back leaves no gap.
     */
    fun nextNumber(
        site: SiteId,
        day: LocalDate,
    ): Int =
        dsl
            .insertInto(VISIT_COUNTER)
            .set(VISIT_COUNTER.TENANT_ID, TenantContext.current().value)
            .set(VISIT_COUNTER.SITE_ID, site.value)
            .set(VISIT_COUNTER.DAY, day)
            .set(VISIT_COUNTER.LAST_VALUE, 1)
            .onConflict(VISIT_COUNTER.TENANT_ID, VISIT_COUNTER.SITE_ID, VISIT_COUNTER.DAY)
            .doUpdate()
            .set(VISIT_COUNTER.LAST_VALUE, VISIT_COUNTER.LAST_VALUE.plus(1))
            .returning(VISIT_COUNTER.LAST_VALUE)
            .fetchSingle()
            .lastValue

    fun insert(visit: Visit) {
        val tenant = TenantContext.current().value
        dsl
            .insertInto(VISIT)
            .set(VISIT.ID, visit.id.value)
            .set(VISIT.TENANT_ID, tenant)
            .set(VISIT.SITE_ID, visit.siteId.value)
            .set(VISIT.NUMBER, visit.number)
            .set(VISIT.PATIENT_ID, visit.patientId.value)
            .set(VISIT.PRIORITY, visit.priority.code)
            .set(VISIT.PATIENT_NUMBER, visit.patient.number)
            .set(VISIT.PATIENT_NAME, visit.patient.fullName)
            .set(VISIT.PATIENT_SEX, visit.patient.sex.code)
            .set(VISIT.PATIENT_BIRTH_DATE, visit.patient.birthDate)
            .set(VISIT.PATIENT_BIRTH_APPROXIMATE, visit.patient.birthDateApproximate)
            .set(VISIT.PATIENT_PREGNANT, visit.patient.pregnant)
            .set(VISIT.CREATED_AT, visit.createdAt.atUtc())
            .set(VISIT.CREATED_BY, visit.createdBy?.value)
            .set(VISIT.RATE_CARD_KIND, visit.rateCard?.kind?.code ?: RateCardKind.WALK_IN.code)
            .set(VISIT.RATE_CARD_ID, visit.rateCard?.id?.value)
            .set(VISIT.RATE_CARD_NAME, visit.rateCard?.name)
            .set(VISIT.RATE_CARD_REFERENCE_LABEL, visit.rateCard?.referenceLabel)
            .set(VISIT.RATE_CARD_REFERENCE, visit.rateCard?.reference)
            .set(VISIT.REFERRING_PRACTITIONER_ID, visit.referringDoctor?.id?.value)
            .set(VISIT.REFERRING_NAME, visit.referringDoctor?.fullName)
            .set(VISIT.REFERRING_QUALIFICATION, visit.referringDoctor?.qualification)
            .execute()
        visit.backEntry?.let { backEntry ->
            dsl
                .insertInto(VISIT_BACK_ENTRY)
                .set(VISIT_BACK_ENTRY.VISIT_ID, visit.id.value)
                .set(VISIT_BACK_ENTRY.TENANT_ID, tenant)
                .set(VISIT_BACK_ENTRY.SITE_ID, visit.siteId.value)
                .set(VISIT_BACK_ENTRY.OCCURRED_AT, backEntry.occurredAt.atUtc())
                .set(VISIT_BACK_ENTRY.PAPER_REFERENCE, backEntry.paperReference)
                .set(VISIT_BACK_ENTRY.RECORDED_AT, backEntry.recordedAt.atUtc())
                .set(VISIT_BACK_ENTRY.RECORDED_BY, backEntry.recordedBy.value)
                .execute()
        }
        val packageIds = insertPackages(visit, tenant)
        dsl
            .batchInsert(
                visit.items.map { item ->
                    dsl.newRecord(ORDER_ITEM).apply {
                        id = item.id.value
                        tenantId = tenant
                        visitId = visit.id.value
                        line = item.line.toShort()
                        testId = item.testId.value
                        testVersionId = item.testVersionId.value
                        testCode = item.testCode
                        testName = item.testName
                        amountPaise = item.amount?.value
                        visitPackageId = item.packageLine?.let(packageIds::getValue)
                        status = item.status.code
                        createdAt = visit.createdAt.atUtc()
                    }
                },
            ).execute()
    }

    /** Inserts [visit]'s packages, and gives the id of each by its line. */
    private fun insertPackages(
        visit: Visit,
        tenant: UUID,
    ): Map<Int, UUID> {
        val ids = visit.packages.associate { it.line to Ids.new() }
        if (visit.packages.isEmpty()) return ids
        dsl
            .batchInsert(
                visit.packages.map { pkg ->
                    dsl.newRecord(VISIT_PACKAGE).apply {
                        id = ids.getValue(pkg.line)
                        tenantId = tenant
                        visitId = visit.id.value
                        line = pkg.line.toShort()
                        packageId = pkg.packageId.value
                        packageCode = pkg.code
                        packageName = pkg.name
                        amountPaise = pkg.amount.value
                        createdAt = visit.createdAt.atUtc()
                    }
                },
            ).execute()
        return ids
    }

    /** Makes [move] with those of [items] it applies to. */
    fun moveItems(
        items: Collection<OrderItemId>,
        move: OrderItemMove,
    ) {
        if (items.isEmpty()) return
        move(move, ORDER_ITEM.ID.`in`(items.map { it.value }))
    }

    /** Makes [move] with those of [visit]'s items it applies to. */
    fun moveItemsOf(
        visit: VisitId,
        move: OrderItemMove,
    ) {
        move(move, ORDER_ITEM.VISIT_ID.eq(visit.value))
    }

    private fun move(
        move: OrderItemMove,
        items: Condition,
    ) {
        val update = dsl.update(ORDER_ITEM).set(ORDER_ITEM.STATUS, move.to.code)
        // A test a signed report has carried stays so, whatever comes after (ADR-100).
        if (move == OrderItemMove.AUTHORISE) update.set(ORDER_ITEM.REPORTED, true)
        update.where(items, ORDER_ITEM.STATUS.`in`(move.from.map { it.code })).execute()
    }

    /**
     * Cancels the tests [cancellations] name, each kept with its reason (ADR-100). The caller holds
     * the visit's lock and has read each test's status under it.
     */
    fun cancelItems(cancellations: List<ItemCancellation>) {
        if (cancellations.isEmpty()) return
        cancellations.forEach { cancellation ->
            dsl
                .insertInto(ITEM_CANCELLATION)
                .set(ITEM_CANCELLATION.ORDER_ITEM_ID, cancellation.orderItemId.value)
                .set(ITEM_CANCELLATION.TENANT_ID, TenantContext.current().value)
                .set(ITEM_CANCELLATION.VISIT_ID, cancellation.visitId.value)
                .set(ITEM_CANCELLATION.PREVIOUS_STATUS, cancellation.previousStatus.code)
                .set(ITEM_CANCELLATION.REASON, cancellation.reason)
                .set(ITEM_CANCELLATION.CANCELLED_BY, cancellation.cancelledBy.value)
                .set(ITEM_CANCELLATION.CANCELLED_AT, cancellation.cancelledAt.atUtc())
                .execute()
        }
        moveItems(cancellations.map { it.orderItemId }, OrderItemMove.CANCEL)
    }

    fun find(id: VisitId): Visit? = dsl.selectFrom(VISIT).where(VISIT.ID.eq(id.value)).fetchOne()?.let { withItems(listOf(it)).single() }

    /** The visit numbered [number]; a lab's visit numbers are unique. */
    fun findByNumber(number: String): Visit? =
        dsl.selectFrom(VISIT).where(VISIT.NUMBER.eq(number)).fetchOne()?.let { withItems(listOf(it)).single() }

    /** Whether a visit at [site] was back-entered from the paper form numbered [paperReference] already. */
    fun paperReferenceUsed(
        site: SiteId,
        paperReference: String,
    ): Boolean =
        dsl.fetchExists(
            VISIT_BACK_ENTRY,
            VISIT_BACK_ENTRY.SITE_ID.eq(site.value),
            VISIT_BACK_ENTRY.PAPER_REFERENCE.eq(paperReference),
        )

    /**
     * [id], locked until the transaction ends, so its referring doctor is corrected one correction
     * at a time; with [items], its tests are held still too, so none moves on while it is cancelled.
     */
    fun lock(
        id: VisitId,
        items: Boolean = false,
    ): Visit? {
        val visit = dsl.selectFrom(VISIT).where(VISIT.ID.eq(id.value)).forUpdate().fetchOne() ?: return null
        if (items) dsl.selectFrom(ORDER_ITEM).where(ORDER_ITEM.VISIT_ID.eq(id.value)).orderBy(ORDER_ITEM.ID).forUpdate().fetch()
        return withItems(listOf(visit)).single()
    }

    /** Names [practitioner] as [id]'s referring doctor, or nobody (ADR-074). */
    fun correctReferrer(
        id: VisitId,
        practitioner: ReferringPractitioner?,
    ) {
        val updated =
            dsl
                .update(VISIT)
                .set(VISIT.REFERRING_PRACTITIONER_ID, practitioner?.id?.value)
                .set(VISIT.REFERRING_NAME, practitioner?.fullName)
                .set(VISIT.REFERRING_QUALIFICATION, practitioner?.qualification)
                .where(VISIT.ID.eq(id.value))
                .execute()
        check(updated == 1) { "A locked visit is the lab's" }
    }

    /** Of [ids], the visits the lab has. */
    fun findAll(ids: Collection<VisitId>): List<Visit> =
        if (ids.isEmpty()) emptyList() else withItems(dsl.selectFrom(VISIT).where(VISIT.ID.`in`(ids.map { it.value })).fetch())

    /** The latest visits of [patients], newest first; at most [limit]. */
    fun ofPatients(
        patients: Collection<PatientId>,
        limit: Int,
    ): List<Visit> =
        withItems(
            dsl
                .selectFrom(VISIT)
                .where(VISIT.PATIENT_ID.`in`(patients.map { it.value }))
                .orderBy(VISIT.CREATED_AT.desc(), VISIT.ID.desc())
                .limit(limit)
                .fetch(),
        )

    private fun withItems(visits: List<VisitRecord>): List<Visit> {
        if (visits.isEmpty()) return emptyList()
        val ids = visits.map { it.id }
        val corrections = patientCorrections.latest(ids)
        val packages = dsl.selectFrom(VISIT_PACKAGE).where(VISIT_PACKAGE.VISIT_ID.`in`(ids)).orderBy(VISIT_PACKAGE.LINE).fetch()
        val packageLines = packages.associate { it.id to it.line.toInt() }
        val items =
            dsl
                .selectFrom(ORDER_ITEM)
                .where(ORDER_ITEM.VISIT_ID.`in`(ids))
                .orderBy(ORDER_ITEM.VISIT_ID, ORDER_ITEM.LINE)
                .fetch()
                .groupBy({ it.visitId }) { toItem(it, it.visitPackageId?.let(packageLines::getValue)) }
        val packagesByVisit = packages.groupBy({ it.visitId }, ::toPackage)
        val sentOutTo = sentOutTo(ids)
        val cancelReasons =
            dsl
                .select(ITEM_CANCELLATION.ORDER_ITEM_ID, ITEM_CANCELLATION.REASON)
                .from(ITEM_CANCELLATION)
                .where(ITEM_CANCELLATION.VISIT_ID.`in`(ids))
                .fetch()
                .associate { it.value1() to it.value2() }
        val backEntries = dsl.selectFrom(VISIT_BACK_ENTRY).where(VISIT_BACK_ENTRY.VISIT_ID.`in`(ids)).fetch().associateBy { it.visitId }
        return visits.map { visit ->
            val visitItems =
                items[visit.id].orEmpty().map { it.copy(sentOutTo = sentOutTo[it.id.value], cancelReason = cancelReasons[it.id.value]) }
            toVisit(visit, visitItems, packagesByVisit[visit.id].orEmpty())
                .copy(backEntry = backEntries[visit.id]?.let(::toBackEntry))
                .correctedBy(corrections[visit.id])
        }
    }

    /** The back-entered visits at [sites] the lab admin hasn't reviewed, the earliest entered first, at most [limit] (ADR-092). */
    fun awaitingReview(
        sites: Collection<SiteId>,
        limit: Int,
    ): List<Visit> =
        withItems(
            dsl
                .select(VISIT.asterisk())
                .from(VISIT)
                .join(VISIT_BACK_ENTRY)
                .on(VISIT_BACK_ENTRY.TENANT_ID.eq(VISIT.TENANT_ID), VISIT_BACK_ENTRY.VISIT_ID.eq(VISIT.ID))
                .where(VISIT.SITE_ID.`in`(sites.map { it.value }), VISIT_BACK_ENTRY.REVIEWED_AT.isNull)
                .orderBy(VISIT_BACK_ENTRY.RECORDED_AT, VISIT.ID)
                .limit(limit)
                .fetchInto(VISIT),
        )

    /** Records the lab admin's review of back-entered visit [id]. */
    fun reviewBackEntry(
        id: VisitId,
        at: Instant,
        by: UserId,
        note: String?,
    ) {
        dsl
            .update(VISIT_BACK_ENTRY)
            .set(VISIT_BACK_ENTRY.REVIEWED_AT, at.atUtc())
            .set(VISIT_BACK_ENTRY.REVIEWED_BY, by.value)
            .set(VISIT_BACK_ENTRY.REVIEW_NOTE, note)
            .where(VISIT_BACK_ENTRY.VISIT_ID.eq(id.value), VISIT_BACK_ENTRY.REVIEWED_AT.isNull)
            .execute()
            .also { check(it == 1) { "Only an unreviewed back-entered visit is reviewed" } }
    }

    private fun toBackEntry(record: VisitBackEntryRecord): VisitBackEntry =
        VisitBackEntry(
            occurredAt = record.occurredAt.toInstant(),
            paperReference = record.paperReference,
            recordedAt = record.recordedAt.toInstant(),
            recordedBy = UserId(record.recordedBy),
            reviewedAt = record.reviewedAt?.toInstant(),
            reviewedBy = record.reviewedBy?.let(::UserId),
            reviewNote = record.reviewNote,
        )

    /** The reference lab each of [visits]' tests sent out went to, as our report names it: its name, then its city. */
    private fun sentOutTo(visits: Collection<UUID>): Map<UUID, String> =
        dsl
            .select(SEND_OUT.ORDER_ITEM_ID, REFERENCE_LAB.NAME, REFERENCE_LAB.CITY)
            .from(SEND_OUT)
            .join(REFERENCE_LAB)
            .on(REFERENCE_LAB.TENANT_ID.eq(SEND_OUT.TENANT_ID), REFERENCE_LAB.ID.eq(SEND_OUT.REFERENCE_LAB_ID))
            .where(SEND_OUT.VISIT_ID.`in`(visits))
            .fetch()
            .associate { it.value1() to listOfNotNull(it.value2(), it.value3()).joinToString(", ") }

    /** Holds [items] still until the transaction ends, and says the visit of each the lab has. */
    fun lockItems(items: Collection<OrderItemId>): Map<OrderItemId, VisitId> =
        if (items.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(ORDER_ITEM.ID, ORDER_ITEM.VISIT_ID)
                .from(ORDER_ITEM)
                .where(ORDER_ITEM.ID.`in`(items.map { it.value }))
                .orderBy(ORDER_ITEM.ID)
                .forUpdate()
                .fetch()
                .associate { OrderItemId(it.value1()) to VisitId(it.value2()) }
        }

    /** Holds [items] still until the transaction ends, and says the status of each the lab has. */
    fun lockItemStatuses(items: Collection<OrderItemId>): Map<OrderItemId, OrderItemStatus> =
        if (items.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(ORDER_ITEM.ID, ORDER_ITEM.STATUS)
                .from(ORDER_ITEM)
                .where(ORDER_ITEM.ID.`in`(items.map { it.value }))
                .orderBy(ORDER_ITEM.ID)
                .forUpdate()
                .fetch()
                .associate { OrderItemId(it.value1()) to OrderItemStatus.fromCode(it.value2()) }
        }

    /** The visit going by [correction], the latest to its patient's details, if it has one (ADR-103). */
    private fun Visit.correctedBy(correction: CorrectedPatient?): Visit =
        if (correction == null) {
            this
        } else {
            copy(
                patient =
                    patient.copy(
                        fullName = correction.fullName,
                        sex = correction.sex,
                        birthDate = correction.birthDate,
                        birthDateApproximate = correction.birthDateApproximate,
                    ),
            )
        }

    private fun toVisit(
        record: VisitRecord,
        items: List<OrderItem>,
        packages: List<VisitPackage>,
    ): Visit =
        Visit(
            id = VisitId(record.id),
            siteId = SiteId(record.siteId),
            number = record.number,
            patientId = PatientId(record.patientId),
            priority = Priority.fromCode(record.priority),
            patient =
                PatientSnapshot(
                    number = record.patientNumber,
                    fullName = record.patientName,
                    sex = Sex.fromCode(record.patientSex),
                    birthDate = record.patientBirthDate,
                    birthDateApproximate = record.patientBirthApproximate,
                    pregnant = record.patientPregnant,
                ),
            items = items,
            createdAt = record.createdAt.toInstant(),
            createdBy = record.createdBy?.let(::UserId),
            rateCard = toRateCard(record),
            packages = packages,
            referringDoctor =
                record.referringPractitionerId?.let { id ->
                    ReferringPractitioner(
                        PractitionerId(id),
                        checkNotNull(record.referringName) { "A visit naming its referring doctor keeps their name" },
                        record.referringQualification,
                    )
                },
        )

    /** The card [record] was priced on; null at the walk-in rate, which names none. */
    private fun toRateCard(record: VisitRecord): VisitRateCard? =
        record.rateCardId?.let { id ->
            VisitRateCard(
                id = RateCardId(id),
                kind = RateCardKind.fromCode(record.rateCardKind),
                name = checkNotNull(record.rateCardName) { "A visit on a card names it" },
                referenceLabel = record.rateCardReferenceLabel,
                reference = record.rateCardReference,
            )
        }

    private fun toPackage(record: VisitPackageRecord): VisitPackage =
        VisitPackage(record.line.toInt(), PackageId(record.packageId), record.packageCode, record.packageName, Paise(record.amountPaise))

    private fun toItem(
        record: OrderItemRecord,
        packageLine: Int?,
    ): OrderItem =
        OrderItem(
            id = OrderItemId(record.id),
            line = record.line.toInt(),
            testId = TestId(record.testId),
            testVersionId = TestVersionId(record.testVersionId),
            testCode = record.testCode,
            testName = record.testName,
            amount = record.amountPaise?.let(::Paise),
            status = OrderItemStatus.fromCode(record.status),
            packageLine = packageLine,
            reported = record.reported,
        )
}
