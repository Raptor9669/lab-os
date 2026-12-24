package com.labos.orders.internal.db

import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.orders.internal.db.jooq.Tables.ORDER_ITEM
import com.labos.orders.internal.db.jooq.Tables.REFERENCE_LAB
import com.labos.orders.internal.db.jooq.Tables.SEND_OUT
import com.labos.orders.internal.db.jooq.Tables.VISIT
import com.labos.orders.internal.db.jooq.tables.records.ReferenceLabRecord
import com.labos.orders.internal.db.jooq.tables.records.SendOutRecord
import com.labos.orders.internal.domain.OrderItemStatus
import com.labos.orders.internal.domain.PrescriptionType
import com.labos.orders.internal.domain.ReferenceLab
import com.labos.orders.internal.domain.ReferenceLabId
import com.labos.orders.internal.domain.SendOut
import com.labos.orders.internal.domain.SendOutId
import com.labos.orders.internal.domain.SendOutReport
import com.labos.orders.internal.domain.SendOutReturn
import com.labos.orders.internal.domain.SendOutStatus
import com.labos.platform.SiteId
import com.labos.platform.StoredFile
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.HexFormat

/** A send-out as the bench's list shows it: with its visit, patient and test. */
internal data class ListedSendOut(
    val sendOut: SendOut,
    val visitNumber: String,
    val patientName: String,
    val testCode: String,
    val testName: String,
)

/** The current lab's reference labs and send-outs (ADR-066). */
@Repository
internal class SendOutRepository(
    private val dsl: DSLContext,
) {
    fun insert(lab: ReferenceLab) {
        dsl
            .insertInto(REFERENCE_LAB)
            .set(REFERENCE_LAB.ID, lab.id.value)
            .set(REFERENCE_LAB.TENANT_ID, TenantContext.current().value)
            .set(REFERENCE_LAB.NAME, lab.name)
            .set(REFERENCE_LAB.CITY, lab.city)
            .set(REFERENCE_LAB.ACCREDITATION, lab.accreditation)
            .set(REFERENCE_LAB.CREATED_AT, lab.createdAt.atUtc())
            .set(REFERENCE_LAB.CREATED_BY, lab.createdBy?.value)
            .execute()
    }

    /** Holds the lab's reference labs still until the transaction ends, so a name is taken once. */
    fun lockReferenceLabs() {
        dsl
            .select(
                DSL.field(
                    "pg_advisory_xact_lock(hashtextextended({0}, 0))",
                    Any::class.java,
                    "orders.reference-labs:${TenantContext.current()}",
                ),
            ).fetch()
    }

    fun findReferenceLab(id: ReferenceLabId): ReferenceLab? =
        dsl.selectFrom(REFERENCE_LAB).where(REFERENCE_LAB.ID.eq(id.value)).fetchOne()?.let(::toReferenceLab)

    /** The reference labs in use, by name. */
    fun referenceLabsInUse(): List<ReferenceLab> =
        dsl
            .selectFrom(REFERENCE_LAB)
            .where(REFERENCE_LAB.RETIRED_AT.isNull)
            .orderBy(DSL.lower(REFERENCE_LAB.NAME), REFERENCE_LAB.ID)
            .fetch()
            .map(::toReferenceLab)

    /** Whether a reference lab in use has [name], whatever its case. */
    fun nameTaken(name: String): Boolean =
        dsl.fetchExists(REFERENCE_LAB, REFERENCE_LAB.RETIRED_AT.isNull, DSL.lower(REFERENCE_LAB.NAME).eq(name.lowercase()))

    fun retire(
        id: ReferenceLabId,
        at: Instant,
        by: UserId?,
    ) {
        dsl
            .update(REFERENCE_LAB)
            .set(REFERENCE_LAB.RETIRED_AT, at.atUtc())
            .set(REFERENCE_LAB.RETIRED_BY, by?.value)
            .where(REFERENCE_LAB.ID.eq(id.value), REFERENCE_LAB.RETIRED_AT.isNull)
            .execute()
    }

    fun insert(sendOuts: List<SendOut>) {
        val tenant = TenantContext.current().value
        dsl
            .batchInsert(
                sendOuts.map {
                    dsl.newRecord(SEND_OUT).apply {
                        id = it.id.value
                        tenantId = tenant
                        orderItemId = it.orderItemId.value
                        visitId = it.visitId.value
                        siteId = it.siteId.value
                        referenceLabId = it.referenceLab.id.value
                        note = it.note
                        dispatchedAt = it.dispatchedAt.atUtc()
                        dispatchedBy = it.dispatchedBy?.value
                    }
                },
            ).execute()
    }

    /** Send-out [id], held still until the transaction ends, or null when the lab has none. */
    fun lockAndFind(id: SendOutId): ListedSendOut? = listed(SEND_OUT.ID.eq(id.value), lock = true).singleOrNull()

    fun find(id: SendOutId): ListedSendOut? = listed(SEND_OUT.ID.eq(id.value)).singleOrNull()

    /** The send-outs of [items] that are out or received, with each test's details. */
    fun ofItems(items: Collection<OrderItemId>): List<ListedSendOut> =
        if (items.isEmpty()) emptyList() else listed(SEND_OUT.ORDER_ITEM_ID.`in`(items.map { it.value }).and(SEND_OUT.RETURNED_AT.isNull))

    /**
     * The send-outs at [sites] in [status]: those out the oldest dispatch first, those received or
     * returned the latest first; at most [limit]. A cancelled test is no longer waited for.
     */
    fun list(
        status: SendOutStatus,
        sites: Collection<SiteId>,
        limit: Int,
    ): List<ListedSendOut> {
        val atSites = SEND_OUT.SITE_ID.`in`(sites.map { it.value })
        return when (status) {
            SendOutStatus.SENT -> {
                listed(
                    atSites
                        .and(SEND_OUT.RECEIVED_AT.isNull)
                        .and(SEND_OUT.RETURNED_AT.isNull)
                        .and(ORDER_ITEM.STATUS.ne(OrderItemStatus.CANCELLED.code)),
                    order = listOf(SEND_OUT.DISPATCHED_AT.asc()),
                    limit = limit,
                )
            }

            SendOutStatus.RECEIVED -> {
                listed(
                    atSites.and(SEND_OUT.RECEIVED_AT.isNotNull).and(SEND_OUT.RETURNED_AT.isNull),
                    order = listOf(SEND_OUT.RECEIVED_AT.desc()),
                    limit = limit,
                )
            }

            SendOutStatus.RETURNED -> {
                listed(atSites.and(SEND_OUT.RETURNED_AT.isNotNull), order = listOf(SEND_OUT.RETURNED_AT.desc()), limit = limit)
            }
        }
    }

    /** Records [report] for send-out [id]; the database keeps it as first received. */
    fun receive(
        id: SendOutId,
        report: SendOutReport,
    ) {
        dsl
            .update(SEND_OUT)
            .set(SEND_OUT.RECEIVED_AT, report.receivedAt.atUtc())
            .set(SEND_OUT.RECEIVED_BY, report.receivedBy?.value)
            .set(SEND_OUT.REFERENCE, report.reference)
            .set(SEND_OUT.FILE_KEY, report.file.key)
            .set(SEND_OUT.CONTENT_TYPE, report.type.mediaType)
            .set(SEND_OUT.SIZE_BYTES, report.sizeBytes)
            .set(SEND_OUT.SHA256, HexFormat.of().parseHex(report.sha256))
            .where(SEND_OUT.ID.eq(id.value))
            .execute()
    }

    /** Records that the test of send-out [id] came back undone; the database keeps it as recorded. */
    fun giveBack(
        id: SendOutId,
        returned: SendOutReturn,
    ) {
        dsl
            .update(SEND_OUT)
            .set(SEND_OUT.RETURNED_AT, returned.at.atUtc())
            .set(SEND_OUT.RETURNED_BY, returned.by?.value)
            .set(SEND_OUT.RETURN_REASON, returned.reason)
            .where(SEND_OUT.ID.eq(id.value))
            .execute()
    }

    private fun listed(
        condition: org.jooq.Condition,
        order: List<org.jooq.SortField<*>> = listOf(SEND_OUT.DISPATCHED_AT.asc()),
        limit: Int? = null,
        lock: Boolean = false,
    ): List<ListedSendOut> {
        val query =
            dsl
                .select(
                    SEND_OUT.asterisk(),
                    REFERENCE_LAB.asterisk(),
                    VISIT.NUMBER,
                    VisitPatientRepository.CURRENT_NAME,
                    ORDER_ITEM.TEST_CODE,
                    ORDER_ITEM.TEST_NAME,
                )
                .from(SEND_OUT)
                .join(REFERENCE_LAB)
                .on(REFERENCE_LAB.TENANT_ID.eq(SEND_OUT.TENANT_ID), REFERENCE_LAB.ID.eq(SEND_OUT.REFERENCE_LAB_ID))
                .join(VISIT)
                .on(VISIT.TENANT_ID.eq(SEND_OUT.TENANT_ID), VISIT.ID.eq(SEND_OUT.VISIT_ID))
                .join(ORDER_ITEM)
                .on(ORDER_ITEM.TENANT_ID.eq(SEND_OUT.TENANT_ID), ORDER_ITEM.ID.eq(SEND_OUT.ORDER_ITEM_ID))
                .where(condition)
                .orderBy(order + SEND_OUT.ID.asc())
        val records = if (lock) query.forUpdate().of(SEND_OUT).fetch() else query.limit(limit ?: Int.MAX_VALUE).fetch()
        return records.map(::toListed)
    }

    private fun toListed(record: Record): ListedSendOut {
        val row = record.into(SEND_OUT)
        return ListedSendOut(
            sendOut = toSendOut(row, toReferenceLab(record.into(REFERENCE_LAB))),
            visitNumber = record.get(VISIT.NUMBER),
            patientName = record.get(VisitPatientRepository.CURRENT_NAME),
            testCode = record.get(ORDER_ITEM.TEST_CODE),
            testName = record.get(ORDER_ITEM.TEST_NAME),
        )
    }

    private fun toSendOut(
        record: SendOutRecord,
        lab: ReferenceLab,
    ): SendOut =
        SendOut(
            id = SendOutId(record.id),
            orderItemId = OrderItemId(record.orderItemId),
            visitId = VisitId(record.visitId),
            siteId = SiteId(record.siteId),
            referenceLab = lab,
            note = record.note,
            dispatchedAt = record.dispatchedAt.toInstant(),
            dispatchedBy = record.dispatchedBy?.let(::UserId),
            report =
                record.fileKey?.let { key ->
                    SendOutReport(
                        file = StoredFile(key),
                        type = PrescriptionType.fromMediaType(checkNotNull(record.contentType) { "A received report has its type" }),
                        sizeBytes = checkNotNull(record.sizeBytes) { "A received report has its size" },
                        sha256 = HexFormat.of().formatHex(record.sha256),
                        reference = record.reference,
                        receivedAt = checkNotNull(record.receivedAt) { "A received report has its time" }.toInstant(),
                        receivedBy = record.receivedBy?.let(::UserId),
                    )
                },
            returned =
                record.returnedAt?.let {
                    SendOutReturn(it.toInstant(), record.returnedBy?.let(::UserId), checkNotNull(record.returnReason))
                },
        )

    private fun toReferenceLab(record: ReferenceLabRecord): ReferenceLab =
        ReferenceLab(
            id = ReferenceLabId(record.id),
            name = record.name,
            city = record.city,
            accreditation = record.accreditation,
            createdAt = record.createdAt.toInstant(),
            createdBy = record.createdBy?.let(::UserId),
            retiredAt = record.retiredAt?.toInstant(),
            retiredBy = record.retiredBy?.let(::UserId),
        )
}
