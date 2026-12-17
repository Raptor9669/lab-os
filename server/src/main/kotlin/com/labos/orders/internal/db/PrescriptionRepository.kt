package com.labos.orders.internal.db

import com.labos.orders.VisitId
import com.labos.orders.internal.db.jooq.Tables.PRESCRIPTION
import com.labos.orders.internal.db.jooq.tables.records.PrescriptionRecord
import com.labos.orders.internal.domain.Prescription
import com.labos.orders.internal.domain.PrescriptionId
import com.labos.orders.internal.domain.PrescriptionType
import com.labos.platform.StoredFile
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.util.HexFormat

/** The current lab's prescriptions, which are only ever added (ADR-058). */
@Repository
internal class PrescriptionRepository(
    private val dsl: DSLContext,
) {
    /** Holds [visit]'s prescriptions until the transaction ends, so two attached at once can't pass its limit. */
    fun lockVisit(visit: VisitId) {
        dsl.select(
            DSL.field(
                "pg_advisory_xact_lock(hashtextextended({0}, 0))",
                Any::class.java,
                "orders.prescriptions:${TenantContext.current()}:$visit",
            ),
        ).fetch()
    }

    fun insert(prescription: Prescription) {
        dsl
            .insertInto(PRESCRIPTION)
            .set(PRESCRIPTION.ID, prescription.id.value)
            .set(PRESCRIPTION.TENANT_ID, TenantContext.current().value)
            .set(PRESCRIPTION.VISIT_ID, prescription.visitId.value)
            .set(PRESCRIPTION.FILE_KEY, prescription.file.key)
            .set(PRESCRIPTION.CONTENT_TYPE, prescription.type.mediaType)
            .set(PRESCRIPTION.SIZE_BYTES, prescription.sizeBytes)
            .set(PRESCRIPTION.SHA256, HexFormat.of().parseHex(prescription.sha256))
            .set(PRESCRIPTION.ATTACHED_AT, prescription.attachedAt.atUtc())
            .set(PRESCRIPTION.ATTACHED_BY, prescription.attachedBy?.value)
            .execute()
    }

    /** [visit]'s prescriptions, in the order they were attached. */
    fun ofVisit(visit: VisitId): List<Prescription> =
        dsl
            .selectFrom(PRESCRIPTION)
            .where(PRESCRIPTION.VISIT_ID.eq(visit.value))
            .orderBy(PRESCRIPTION.ATTACHED_AT, PRESCRIPTION.ID)
            .fetch()
            .map(::toPrescription)

    fun find(
        visit: VisitId,
        id: PrescriptionId,
    ): Prescription? =
        dsl
            .selectFrom(PRESCRIPTION)
            .where(PRESCRIPTION.ID.eq(id.value))
            .and(PRESCRIPTION.VISIT_ID.eq(visit.value))
            .fetchOne()
            ?.let(::toPrescription)

    private fun toPrescription(record: PrescriptionRecord): Prescription =
        Prescription(
            id = PrescriptionId(record.id),
            visitId = VisitId(record.visitId),
            file = StoredFile(record.fileKey),
            type = PrescriptionType.fromMediaType(record.contentType),
            sizeBytes = record.sizeBytes,
            sha256 = HexFormat.of().formatHex(record.sha256),
            attachedAt = record.attachedAt.toInstant(),
            attachedBy = record.attachedBy?.let(::UserId),
        )
}
