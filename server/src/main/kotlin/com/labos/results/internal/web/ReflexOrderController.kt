package com.labos.results.internal.web

import com.labos.orders.VisitId
import com.labos.platform.ETags
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.app.DecideReflexes
import com.labos.results.internal.app.ReflexRecord
import com.labos.results.internal.domain.ReflexOrder
import com.labos.results.internal.domain.ReflexOrderId
import com.labos.results.internal.web.api.ReflexOrdersApi
import com.labos.results.internal.web.api.model.Flag
import com.labos.results.internal.web.api.model.ReflexDecline
import com.labos.results.internal.web.api.model.ReflexOrderList
import com.labos.results.internal.web.api.model.ReflexOrderStatus
import com.labos.results.internal.web.api.model.ReflexTest
import com.labos.results.internal.web.api.model.ReflexValue
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.results.internal.web.api.model.ReflexOrder as ReflexOrderView

/** Reflex tests waiting for a signatory, and what they decide (contract: results.yaml, ADR-112). Its ETag is its version. */
@RestController
internal class ReflexOrderController(
    private val decide: DecideReflexes,
) : ReflexOrdersApi {
    @Requires(ResultsPermissions.VIEW, Purpose.CARE)
    override fun listReflexOrders(visitId: UUID?): ResponseEntity<ReflexOrderList> =
        decide.waiting(visitId?.let(::VisitId)).let { listed ->
            ResponseEntity.ok(ReflexOrderList(listed.items.map { it.toView() }, listed.more))
        }

    @Requires(ResultsPermissions.DECIDE_REFLEX, Purpose.CARE)
    override fun approveReflexOrder(
        reflexOrderId: UUID,
        ifMatch: String,
    ): ResponseEntity<ReflexOrderView> = respond(decide.approve(ReflexOrderId(reflexOrderId), ETags.expectedVersion(ifMatch)))

    @Requires(ResultsPermissions.DECIDE_REFLEX, Purpose.CARE)
    override fun declineReflexOrder(
        reflexOrderId: UUID,
        ifMatch: String,
        reflexDecline: ReflexDecline,
    ): ResponseEntity<ReflexOrderView> =
        respond(decide.decline(ReflexOrderId(reflexOrderId), ETags.expectedVersion(ifMatch), reflexDecline.note))

    private fun respond(reflex: ReflexOrder): ResponseEntity<ReflexOrderView> =
        ResponseEntity.ok().eTag(ETags.of(reflex.version)).body(decide.record(reflex).toView())
}

private fun ReflexRecord.toView(): ReflexOrderView {
    val definition = source.version.parameters.first { it.code == reflex.parameterCode }
    return ReflexOrderView(
        id = reflex.id.value,
        version = reflex.version,
        status = ReflexOrderStatus.forValue(reflex.status.code),
        proposedAt = reflex.proposedAt.atUtc(),
        source = source.toSummary(),
        parameterName = definition.name,
        value =
            if (!valueShown) {
                null
            } else {
                ReflexValue(
                    reportedValue = value.evaluation.reported,
                    unit = value.evaluation.unit,
                    flag = value.evaluation.flag?.let { Flag.forValue(it.code) },
                    range = value.evaluation.range?.toView(definition.decimals),
                )
            },
        ruleSource = rule.source,
        test = test?.let { ReflexTest(it.id.value, it.code, it.name) },
        keepsUntil = keepsUntil?.atUtc(),
        note = reflex.note,
        orderItemId = reflex.orderItemId?.value,
    )
}
