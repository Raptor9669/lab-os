package com.labos.orders.internal

import com.labos.integration.Fhir
import com.labos.integration.FhirServiceRequest
import com.labos.orders.internal.db.jooq.Tables.ORDER_ITEM
import com.labos.orders.internal.db.jooq.Tables.PRESCRIPTION
import com.labos.orders.internal.db.jooq.Tables.SEND_OUT
import com.labos.orders.internal.db.jooq.Tables.VISIT
import com.labos.orders.internal.domain.OrderItemStatus
import com.labos.orders.internal.domain.Priority
import com.labos.platform.ExportArchive
import com.labos.platform.FileStore
import com.labos.platform.StoredFile
import com.labos.platform.TenantExportPart
import com.labos.platform.storedFile
import org.jooq.DSLContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Orders' share of the tenant export (ADR-091): its tables; each test ordered as a FHIR
 * ServiceRequest, grouped by its visit's number as the requisition; and the prescriptions and
 * reference labs' reports the desk uploaded.
 */
internal class OrdersExportPart(
    private val dsl: DSLContext,
    private val fhir: Fhir,
    private val files: FileStore,
) : TenantExportPart(module = "orders", schema = "orders") {
    override fun write(archive: ExportArchive) {
        writeRequests(archive)
        listOf(PRESCRIPTION.FILE_KEY, SEND_OUT.FILE_KEY).forEach { key ->
            dsl
                .select(key)
                .from(key.table)
                .where(key.isNotNull)
                .orderBy(key)
                .fetchSize(FETCH_SIZE)
                .fetchLazy()
                .use { cursor -> cursor.forEach { archive.storedFile(files, StoredFile(it.value1())) } }
        }
    }

    private fun writeRequests(archive: ExportArchive) {
        dsl
            .select(
                ORDER_ITEM.ID,
                ORDER_ITEM.TEST_CODE,
                ORDER_ITEM.TEST_NAME,
                ORDER_ITEM.STATUS,
                ORDER_ITEM.CREATED_AT,
                VISIT.NUMBER,
                VISIT.PATIENT_ID,
                VISIT.SITE_ID,
                VISIT.PRIORITY,
                VISIT.REFERRING_PRACTITIONER_ID,
            ).from(ORDER_ITEM)
            .join(VISIT)
            .on(VISIT.ID.eq(ORDER_ITEM.VISIT_ID))
            .orderBy(ORDER_ITEM.ID)
            .fetchSize(FETCH_SIZE)
            .fetchLazy()
            .use { cursor ->
                archive.ndjson(
                    "fhir/ServiceRequest.ndjson",
                    cursor.iterator().asSequence().map { item ->
                        fhir.serviceRequest(
                            FhirServiceRequest(
                                id = item.get(ORDER_ITEM.ID),
                                patientId = item.get(VISIT.PATIENT_ID),
                                visitNumber = item.get(VISIT.NUMBER),
                                siteId = item.get(VISIT.SITE_ID),
                                testCode = item.get(ORDER_ITEM.TEST_CODE),
                                testName = item.get(ORDER_ITEM.TEST_NAME),
                                status = statusOf(item.get(ORDER_ITEM.STATUS)),
                                urgent = Priority.fromCode(item.get(VISIT.PRIORITY)) == Priority.URGENT,
                                authoredOn = item.get(ORDER_ITEM.CREATED_AT).toInstant(),
                                requesterId = item.get(VISIT.REFERRING_PRACTITIONER_ID),
                            ),
                        )
                    },
                )
            }
    }

    /** A cancelled test is revoked; one reported or sent on is completed; the rest are active. */
    private fun statusOf(code: String): FhirServiceRequest.Status =
        when (OrderItemStatus.fromCode(code)) {
            OrderItemStatus.CANCELLED -> FhirServiceRequest.Status.REVOKED

            OrderItemStatus.AUTHORISED, OrderItemStatus.RELEASED, OrderItemStatus.DELIVERED -> FhirServiceRequest.Status.COMPLETED

            OrderItemStatus.ORDERED,
            OrderItemStatus.IN_PROCESS,
            OrderItemStatus.RESULTED,
            OrderItemStatus.TECHNICALLY_VALIDATED,
            OrderItemStatus.SENT_OUT,
            OrderItemStatus.RESULT_RECEIVED,
            -> FhirServiceRequest.Status.ACTIVE
        }

    private companion object {
        const val FETCH_SIZE = 1_000
    }
}

@Configuration(proxyBeanMethods = false)
internal class OrdersExportConfiguration {
    @Bean
    fun ordersExportPart(
        dsl: DSLContext,
        fhir: Fhir,
        files: FileStore,
    ): TenantExportPart = OrdersExportPart(dsl, fhir, files)
}
