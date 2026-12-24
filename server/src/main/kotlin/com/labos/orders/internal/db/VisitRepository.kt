package com.labos.orders.internal.db

import com.labos.catalog.PackageId
import com.labos.catalog.PanelId
import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.identity.BornBetween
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
import com.labos.orders.internal.db.jooq.Tables.TESTING_WITHDRAWAL
import com.labos.orders.internal.db.jooq.Tables.VISIT
import com.labos.orders.internal.db.jooq.Tables.VISIT_BACK_ENTRY
import com.labos.orders.internal.db.jooq.Tables.VISIT_COUNTER
import com.labos.orders.internal.db.jooq.Tables.VISIT_PACKAGE
import com.labos.orders.internal.db.jooq.Tables.VISIT_PANEL
import com.labos.orders.internal.db.jooq.tables.records.OrderItemRecord
import com.labos.orders.internal.db.jooq.tables.records.VisitBackEntryRecord
import com.labos.orders.internal.db.jooq.tables.records.VisitPackageRecord
import com.labos.orders.internal.db.jooq.tables.records.VisitRecord
import com.labos.orders.internal.domain.CorrectedPrices
import com.labos.orders.internal.domain.OrderItem
import com.labos.orders.internal.domain.OrderItemStatus
import com.labos.orders.internal.domain.PatientSnapshot
import com.labos.orders.internal.domain.PregnancyRecord
import com.labos.orders.internal.domain.Priority
import com.labos.orders.internal.domain.Visit
import com.labos.orders.internal.domain.VisitBackEntry
import com.labos.orders.internal.domain.VisitPackage
import com.labos.orders.internal.domain.VisitPanel
import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.pricing.RateCardId
import com.labos.pricing.RateCardKind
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
    private val pregnancyCorrections: PregnancyCorrectionRepository,
    private val testingWithdrawals: TestingWithdrawalRepository,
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
            .set(VISIT.PATIENT_BORN_FROM, visit.patient.born.from)
            .set(VISIT.PATIENT_BORN_UNTIL, visit.patient.born.until)
            .set(VISIT.PATIENT_PREGNANT, visit.patient.pregnancy.pregnant)
            .set(VISIT.PATIENT_GESTATION_WEEKS, visit.patient.pregnancy.weeks?.toShort())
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
        val panelIds = insertPanels(visit, tenant)
        dsl
            .batchInsert(
                visit.items.map {
                    record(visit.id, it, visit.createdAt, it.packageLine?.let(packageIds::getValue), it.panelLine?.let(panelIds::getValue))
                },
            ).execute()
    }

    /** Adds [item], priced on its own, to [visit], whose lock the caller holds (ADR-112). */
    fun addItem(
        visit: VisitId,
        item: OrderItem,
        at: Instant,
    ) {
        dsl.executeInsert(record(visit, item, at, packageId = null, panelId = null))
    }

    private fun record(
        visit: VisitId,
        item: OrderItem,
        at: Instant,
        packageId: UUID?,
        panelId: UUID?,
    ): OrderItemRecord =
        dsl.newRecord(ORDER_ITEM).apply {
            id = item.id.value
            tenantId = TenantContext.current().value
            visitId = visit.value
            line = item.line.toShort()
            testId = item.testId.value
            testVersionId = item.testVersionId.value
            testCode = item.testCode
            testName = item.testName
            amountPaise = item.amount?.value
            visitPackageId = packageId
            visitPanelId = panelId
            status = item.status.code
            createdAt = at.atUtc()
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

    /** Inserts [visit]'s panels, and gives the id of each by its line. */
    private fun insertPanels(
        visit: Visit,
        tenant: UUID,
    ): Map<Int, UUID> {
        val ids = visit.panels.associate { it.line to Ids.new() }
        if (visit.panels.isEmpty()) return ids
        dsl
            .batchInsert(
                visit.panels.map { panel ->
                    dsl.newRecord(VISIT_PANEL).apply {
                        id = ids.getValue(panel.line)
                        tenantId = tenant
                        visitId = visit.id.value
                        line = panel.line.toShort()
                        panelId = panel.panelId.value
                        panelCode = panel.code
                        panelName = panel.name
                        createdAt = visit.createdAt.atUtc()
                    }
                },
            ).execute()
        return ids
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

    /** Prices [id] on [card], or at the walk-in rate, its tests and packages at [prices] (ADR-153). */
    fun reprice(
        id: VisitId,
        card: VisitRateCard?,
        prices: CorrectedPrices,
    ) {
        dsl
            .update(VISIT)
            .set(VISIT.RATE_CARD_KIND, card?.kind?.code ?: RateCardKind.WALK_IN.code)
            .set(VISIT.RATE_CARD_ID, card?.id?.value)
            .set(VISIT.RATE_CARD_NAME, card?.name)
            .set(VISIT.RATE_CARD_REFERENCE_LABEL, card?.referenceLabel)
            .set(VISIT.RATE_CARD_REFERENCE, card?.reference)
            .where(VISIT.ID.eq(id.value))
            .execute()
        prices.items.forEach { (line, amount) ->
            dsl
                .update(ORDER_ITEM)
                .set(ORDER_ITEM.AMOUNT_PAISE, amount.value)
                .where(ORDER_ITEM.VISIT_ID.eq(id.value), ORDER_ITEM.LINE.eq(line.toShort()))
                .execute()
        }
        prices.packages.forEach { (line, amount) ->
            dsl
                .update(VISIT_PACKAGE)
                .set(VISIT_PACKAGE.AMOUNT_PAISE, amount.value)
                .where(VISIT_PACKAGE.VISIT_ID.eq(id.value), VISIT_PACKAGE.LINE.eq(line.toShort()))
                .execute()
        }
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

    /** Every visit made under any of [patients]. */
    fun linesMadeBetween(
        site: SiteId,
        from: Instant,
        until: Instant,
    ): Map<VisitId, Set<Int>> =
        dsl
            .select(ORDER_ITEM.VISIT_ID, ORDER_ITEM.LINE)
            .from(VISIT)
            .join(ORDER_ITEM)
            .on(ORDER_ITEM.VISIT_ID.eq(VISIT.ID))
            .where(VISIT.SITE_ID.eq(site.value), VISIT.CREATED_AT.ge(from.atUtc()), VISIT.CREATED_AT.lt(until.atUtc()))
            .and(ORDER_ITEM.STATUS.ne(OrderItemStatus.CANCELLED.code))
            .fetch()
            .groupBy({ VisitId(it.value1()) }, { it.value2().toInt() })
            .mapValues { (_, lines) -> lines.toSet() }

    fun idsOf(patients: Collection<PatientId>): List<VisitId> =
        dsl
            .select(VISIT.ID)
            .from(VISIT)
            .where(VISIT.PATIENT_ID.`in`(patients.map { it.value }))
            .fetch { VisitId(it.value1()) }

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

    /** The visits registered at [site] from [from] until [until], newest first; at most [limit]. */
    fun registeredAt(
        site: SiteId,
        from: Instant,
        until: Instant,
        limit: Int,
    ): List<Visit> =
        withItems(
            dsl
                .selectFrom(VISIT)
                .where(VISIT.SITE_ID.eq(site.value), VISIT.CREATED_AT.ge(from.atUtc()), VISIT.CREATED_AT.lt(until.atUtc()))
                .orderBy(VISIT.CREATED_AT.desc(), VISIT.ID.desc())
                .limit(limit)
                .fetch(),
        )

    private fun withItems(visits: List<VisitRecord>): List<Visit> {
        if (visits.isEmpty()) return emptyList()
        val ids = visits.map { it.id }
        val corrections = patientCorrections.latest(ids)
        val pregnancies = pregnancyCorrections.latest(ids)
        val packages = dsl.selectFrom(VISIT_PACKAGE).where(VISIT_PACKAGE.VISIT_ID.`in`(ids)).orderBy(VISIT_PACKAGE.LINE).fetch()
        val packageLines = packages.associate { it.id to it.line.toInt() }
        val panels = dsl.selectFrom(VISIT_PANEL).where(VISIT_PANEL.VISIT_ID.`in`(ids)).orderBy(VISIT_PANEL.LINE).fetch()
        val panelLines = panels.associate { it.id to it.line.toInt() }
        val items =
            dsl
                .selectFrom(ORDER_ITEM)
                .where(ORDER_ITEM.VISIT_ID.`in`(ids))
                .orderBy(ORDER_ITEM.VISIT_ID, ORDER_ITEM.LINE)
                .fetch()
                .groupBy({ it.visitId }) {
                    toItem(it, it.visitPackageId?.let(packageLines::getValue)).copy(panelLine = it.visitPanelId?.let(panelLines::getValue))
                }
        val packagesByVisit = packages.groupBy({ it.visitId }, ::toPackage)
        val panelsByVisit =
            panels.groupBy({ it.visitId }) { VisitPanel(it.line.toInt(), PanelId(it.panelId), it.panelCode, it.panelName) }
        val sentOutTo = sentOutTo(ids)
        val cancellations =
            dsl
                .select(ITEM_CANCELLATION.ORDER_ITEM_ID, ITEM_CANCELLATION.REASON, ITEM_CANCELLATION.WITHDRAWN)
                .from(ITEM_CANCELLATION)
                .where(ITEM_CANCELLATION.VISIT_ID.`in`(ids))
                .fetch()
                .associateBy { it.value1() }
        val withdrawals = testingWithdrawals.openOn(ids)
        val backEntries = dsl.selectFrom(VISIT_BACK_ENTRY).where(VISIT_BACK_ENTRY.VISIT_ID.`in`(ids)).fetch().associateBy { it.visitId }
        return visits.map { visit ->
            val visitItems =
                items[visit.id].orEmpty().map {
                    val cancellation = cancellations[it.id.value]
                    it.copy(
                        sentOutTo = sentOutTo[it.id.value],
                        cancelReason = cancellation?.value2(),
                        withdrawn = cancellation?.value3() == true,
                    )
                }
            toVisit(visit, visitItems, packagesByVisit[visit.id].orEmpty())
                .copy(
                    panels = panelsByVisit[visit.id].orEmpty(),
                    backEntry = backEntries[visit.id]?.let(::toBackEntry),
                    testingWithdrawnAt = withdrawals[visit.id]?.takeIf { visitItems.any { item -> item.cancellable } },
                )
                .correctedBy(corrections[visit.id])
                .let { made -> pregnancies[visit.id]?.let { made.copy(patient = made.patient.copy(pregnancy = it)) } ?: made }
        }
    }

    /**
     * The visits at [sites] with unfinished tests whose patient withdrew their consent to testing,
     * the earliest withdrawn first, at most [limit] (ADR-133).
     */
    fun testingWithdrawn(
        sites: Collection<SiteId>,
        limit: Int,
    ): List<Visit> =
        withItems(
            dsl
                .select(VISIT.asterisk())
                .from(VISIT)
                .join(TESTING_WITHDRAWAL)
                .on(TESTING_WITHDRAWAL.TENANT_ID.eq(VISIT.TENANT_ID), TESTING_WITHDRAWAL.VISIT_ID.eq(VISIT.ID))
                .where(
                    VISIT.SITE_ID.`in`(sites.map { it.value }),
                    TESTING_WITHDRAWAL.ENDED_AT.isNull,
                    TestingWithdrawalRepository.hasCancellableTests,
                ).orderBy(TESTING_WITHDRAWAL.WITHDRAWN_AT, VISIT.ID)
                .limit(limit)
                .fetchInto(VISIT),
        )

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
            .where(SEND_OUT.VISIT_ID.`in`(visits), SEND_OUT.RETURNED_AT.isNull)
            .fetch()
            .associate { it.value1() to listOfNotNull(it.value2(), it.value3()).joinToString(", ") }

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
                        born = correction.born,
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
                    born = BornBetween(record.patientBornFrom, record.patientBornUntil),
                    pregnancy = PregnancyRecord(record.patientPregnant, record.patientGestationWeeks?.toInt()),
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
