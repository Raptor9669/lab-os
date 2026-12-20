package com.labos.orders.internal.web

import com.labos.identity.PatientId
import com.labos.identity.PractitionerId
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.app.CancelTests
import com.labos.orders.internal.app.CorrectReferrers
import com.labos.orders.internal.app.CreateVisit
import com.labos.orders.internal.app.FindVisits
import com.labos.orders.internal.web.api.VisitsApi
import com.labos.orders.internal.web.api.model.NewVisit
import com.labos.orders.internal.web.api.model.ReferrerCorrectionRequest
import com.labos.orders.internal.web.api.model.TestCancellationRequest
import com.labos.orders.internal.web.api.model.Visit
import com.labos.orders.internal.web.api.model.VisitList
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.UUID

/** A patient's visits (contract: contracts/openapi/orders/orders.yaml, ADR-039). */
@RestController
internal class VisitController(
    private val createVisit: CreateVisit,
    private val findVisits: FindVisits,
    private val correctReferrers: CorrectReferrers,
    private val cancelTests: CancelTests,
    private val idempotency: Idempotency,
) : VisitsApi {
    @Requires(OrdersPermissions.CREATE_VISITS, Purpose.CARE)
    override fun createVisit(
        idempotencyKey: UUID,
        newVisit: NewVisit,
    ): ResponseEntity<Visit> =
        idempotency
            .execute(idempotencyKey, CREATE_OPERATION, newVisit) {
                IdempotentResponse.created(findVisits.details(listOf(createVisit.create(newVisit.toForm()))).single().toView())
            }.toResponseEntity { visit -> location(URI.create("$VISITS/${visit.id}")) }

    @Requires(OrdersPermissions.VIEW_VISITS, Purpose.CARE)
    override fun getVisit(visitId: UUID): ResponseEntity<Visit> = ResponseEntity.ok(findVisits.get(VisitId(visitId)).toView())

    @Requires(OrdersPermissions.CORRECT_VISITS, Purpose.CARE)
    override fun correctReferringDoctor(
        visitId: UUID,
        idempotencyKey: UUID,
        referrerCorrectionRequest: ReferrerCorrectionRequest,
    ): ResponseEntity<Visit> =
        idempotency
            .execute(idempotencyKey, CORRECT_OPERATION, mapOf("visit" to visitId, "correction" to referrerCorrectionRequest)) {
                correctReferrers.correct(
                    VisitId(visitId),
                    referrerCorrectionRequest.referringPractitionerId?.let(::PractitionerId),
                    referrerCorrectionRequest.reason,
                )
                IdempotentResponse.created(findVisits.get(VisitId(visitId)).toView())
            }.toResponseEntity()

    @Requires(OrdersPermissions.CANCEL_TESTS, Purpose.CARE)
    override fun cancelTests(
        visitId: UUID,
        idempotencyKey: UUID,
        testCancellationRequest: TestCancellationRequest,
    ): ResponseEntity<Visit> =
        idempotency
            .execute(idempotencyKey, CANCEL_OPERATION, mapOf("visit" to visitId, "cancellation" to testCancellationRequest)) {
                val items = testCancellationRequest.orderItemIds.map(::OrderItemId)
                cancelTests.cancel(VisitId(visitId), items, testCancellationRequest.reason)
                IdempotentResponse.created(findVisits.get(VisitId(visitId)).toView())
            }.toResponseEntity()

    @Requires(OrdersPermissions.VIEW_VISITS, Purpose.CARE)
    override fun listPatientVisits(patientId: UUID): ResponseEntity<VisitList> =
        ResponseEntity.ok(VisitList(findVisits.ofPatient(PatientId(patientId)).map { it.toView() }))

    private companion object {
        const val VISITS = "/api/v1/orders/visits"
        const val CREATE_OPERATION = "orders.visit.create"
        const val CORRECT_OPERATION = "orders.visit.correct"
        const val CANCEL_OPERATION = "orders.visit.cancel-tests"
    }
}
