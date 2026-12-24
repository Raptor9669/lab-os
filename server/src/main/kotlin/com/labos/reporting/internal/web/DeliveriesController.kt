package com.labos.reporting.internal.web

import com.labos.connect.PrinterId
import com.labos.integration.MessageChannel
import com.labos.orders.VisitId
import com.labos.platform.ETags
import com.labos.platform.EmailAddresses
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.app.DeliverReports
import com.labos.reporting.internal.app.DeliveryOptions
import com.labos.reporting.internal.app.DeliveryRequest
import com.labos.reporting.internal.app.DeliverySettingsForm
import com.labos.reporting.internal.app.HandoverDesk
import com.labos.reporting.internal.app.HandoverRow
import com.labos.reporting.internal.app.PrintReports
import com.labos.reporting.internal.app.Stationery
import com.labos.reporting.internal.app.WithdrawReportLink
import com.labos.reporting.internal.domain.Delivery
import com.labos.reporting.internal.domain.DeliverySettings
import com.labos.reporting.internal.domain.HandoverClosing
import com.labos.reporting.internal.web.api.DeliveryApi
import com.labos.reporting.internal.web.api.model.DeliveryChannel
import com.labos.reporting.internal.web.api.model.DeliveryLanguage
import com.labos.reporting.internal.web.api.model.DeliveryMobile
import com.labos.reporting.internal.web.api.model.DeliveryReferrer
import com.labos.reporting.internal.web.api.model.DeliverySettingsChange
import com.labos.reporting.internal.web.api.model.DeliveryStatus
import com.labos.reporting.internal.web.api.model.HandoverCause
import com.labos.reporting.internal.web.api.model.HandoverList
import com.labos.reporting.internal.web.api.model.HandoverRecord
import com.labos.reporting.internal.web.api.model.HandoverWaiting
import com.labos.reporting.internal.web.api.model.NewDelivery
import com.labos.reporting.internal.web.api.model.NewDoctorDelivery
import com.labos.reporting.internal.web.api.model.NewReportPrint
import com.labos.reporting.internal.web.api.model.QuietHours
import com.labos.reporting.internal.web.api.model.ReportDeliveries
import com.labos.reporting.internal.web.api.model.ReportHold
import com.labos.reporting.internal.web.api.model.ReportPrint
import com.labos.reporting.internal.web.api.model.ReportPrinter
import com.labos.reporting.internal.web.api.model.ReportStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.reporting.internal.web.api.model.Delivery as DeliveryView
import com.labos.reporting.internal.web.api.model.DeliverySettings as DeliverySettingsView
import com.labos.reporting.internal.web.api.model.Handover as HandoverView

/** Sending signed reports to patients as links (contract: contracts/openapi/reporting/reporting.yaml, ADR-050). */
@RestController
internal class DeliveriesController(
    private val deliver: DeliverReports,
    private val prints: PrintReports,
    private val withdraw: WithdrawReportLink,
    private val handovers: HandoverDesk,
    private val idempotency: Idempotency,
) : DeliveryApi {
    @Requires(ReportingPermissions.DELIVER, Purpose.CARE)
    override fun listHandovers(): ResponseEntity<HandoverList> =
        handovers.list().let { listed ->
            ResponseEntity.ok(HandoverList(listed.items.map { it.toView() }, listed.more))
        }

    @Requires(ReportingPermissions.DELIVER, Purpose.CARE)
    override fun recordHandover(
        handoverId: UUID,
        handoverRecord: HandoverRecord,
    ): ResponseEntity<Unit> {
        handovers.record(handoverId, HandoverClosing.fromCode(handoverRecord.how.value), handoverRecord.note)
        return ResponseEntity.noContent().build()
    }

    @Requires(ReportingPermissions.DELIVER, Purpose.CARE)
    override fun listDeliveries(
        visitId: UUID,
    ): ResponseEntity<ReportDeliveries> = ResponseEntity.ok(deliver.options(VisitId(visitId)).toView())

    @Requires(ReportingPermissions.DELIVER, Purpose.CARE)
    override fun withdrawDelivery(
        visitId: UUID,
        deliveryId: UUID,
    ): ResponseEntity<ReportDeliveries> {
        withdraw.withdraw(VisitId(visitId), deliveryId)
        return ResponseEntity.ok(deliver.options(VisitId(visitId)).toView())
    }

    @Requires(ReportingPermissions.DELIVER, Purpose.CARE)
    override fun deliverReport(
        visitId: UUID,
        idempotencyKey: UUID,
        newDelivery: NewDelivery,
    ): ResponseEntity<DeliveryView> =
        idempotency
            .execute(idempotencyKey, DELIVER, mapOf("visit" to visitId, "delivery" to newDelivery)) {
                val request =
                    DeliveryRequest(MessageChannel.fromCode(newDelivery.channel.value), newDelivery.mobile, newDelivery.language.value)
                val sent = deliver.send(VisitId(visitId), request)
                IdempotentResponse.created(sent.delivery.toView(sent.versionNumber, sent.sentBy))
            }.toResponseEntity()

    @Requires(ReportingPermissions.DELIVER, Purpose.CARE)
    override fun deliverReportToDoctor(
        visitId: UUID,
        idempotencyKey: UUID,
        newDoctorDelivery: NewDoctorDelivery,
    ): ResponseEntity<DeliveryView> =
        idempotency
            .execute(idempotencyKey, DELIVER_TO_DOCTOR, mapOf("visit" to visitId, "delivery" to newDoctorDelivery)) {
                val sent =
                    deliver.sendToDoctor(
                        VisitId(visitId),
                        MessageChannel.fromCode(newDoctorDelivery.channel.value),
                        newDoctorDelivery.language.value,
                    )
                IdempotentResponse.created(sent.delivery.toView(sent.versionNumber, sent.sentBy))
            }.toResponseEntity()

    @Requires(ReportingPermissions.DELIVER, Purpose.CARE)
    override fun printReport(
        visitId: UUID,
        idempotencyKey: UUID,
        newReportPrint: NewReportPrint,
    ): ResponseEntity<ReportPrint> =
        idempotency
            .execute(idempotencyKey, PRINT, mapOf("visit" to visitId, "print" to newReportPrint)) {
                val printed =
                    prints.print(
                        VisitId(visitId),
                        PrinterId(newReportPrint.printerId),
                        newReportPrint.copies,
                        Stationery.entries.first { it.code == newReportPrint.stationery.value },
                    )
                IdempotentResponse.created(
                    ReportPrint(
                        printed.printJob.value,
                        ReportPrinter(printed.printer.id.value, printed.printer.name),
                        printed.versionNumber,
                    ),
                )
            }.toResponseEntity()

    @Requires(ReportingPermissions.CONFIGURE_DELIVERY, Purpose.CARE)
    override fun getDeliverySettings(): ResponseEntity<DeliverySettingsView> = respond(deliver.settings())

    @Requires(ReportingPermissions.CONFIGURE_DELIVERY, Purpose.CARE)
    override fun changeDeliverySettings(
        ifMatch: String,
        deliverySettingsChange: DeliverySettingsChange,
    ): ResponseEntity<DeliverySettingsView> =
        respond(
            deliver.changeSettings(
                ETags.expectedVersion(ifMatch),
                DeliverySettingsForm(
                    automatic = deliverySettingsChange.automatic,
                    linkDays = deliverySettingsChange.linkDays,
                    holdForDues = deliverySettingsChange.holdForDues ?: false,
                    quietFrom = deliverySettingsChange.quietHours?.from,
                    quietUntil = deliverySettingsChange.quietHours?.until,
                    resultsOnPage = deliverySettingsChange.resultsOnPage ?: false,
                ),
            ),
        )

    private fun respond(settings: DeliverySettings): ResponseEntity<DeliverySettingsView> =
        ResponseEntity.ok().eTag(
            ETags.of(settings.version),
        ).body(
            DeliverySettingsView(
                automatic = settings.automatic,
                linkDays = settings.linkDays,
                version = settings.version,
                holdForDues = settings.holdForDues,
                quietHours = settings.quietHours?.let { QuietHours(it.from.toString(), it.until.toString()) },
                resultsOnPage = settings.resultsOnPage,
            ),
        )

    private fun DeliveryOptions.toView(): ReportDeliveries =
        ReportDeliveries(
            reportId = report?.id?.value,
            patientId = patient?.value,
            siteId = report?.siteId?.value,
            reportStatus = report?.let { ReportStatus.forValue(it.status.code) },
            sensitive = sensitive,
            heldFor = heldForDues?.let { ReportHold.forValue(it.reason.code) },
            heldForDuesPaise = heldForDues?.due?.value,
            beingAmended = beingAmended,
            interim = interim,
            handovers = handovers.map { it.toView() },
            mobiles = mobiles.mapIndexed { index, mobile -> DeliveryMobile(index, mobile.lastFour, mobile.relationship) },
            email = email?.let(EmailAddresses::masked),
            channels = channels.map { DeliveryChannel.forValue(it.code) },
            language = DeliveryLanguage.forValue(language),
            referrer =
                referrer?.let {
                    DeliveryReferrer(
                        practitionerId = it.doctor.id.value,
                        name = it.doctor.fullName,
                        qualification = it.doctor.qualification,
                        lastFour = it.mobile?.takeLast(LAST_DIGITS),
                    )
                },
            letterhead = letterhead,
            items =
                deliveries.map { delivery ->
                    delivery.toView(versionNumbers.getValue(delivery.versionId), delivery.requestedBy?.let { senders[it] })
                },
        )

    private fun HandoverRow.toView(): HandoverView =
        HandoverView(
            id = open.handover.id,
            reportId = open.handover.reportId.value,
            visitId = open.visitId.value,
            visitNumber = visitNumber,
            patientName = patient?.fullName.orEmpty(),
            patientNumber = patient?.number.orEmpty(),
            versionNumber = open.versionNumber,
            signedAt = open.signedAt.atUtc(),
            cause = HandoverCause.forValue(open.handover.cause.code),
            waitingFor = HandoverWaiting.forValue(open.handover.waiting.code),
            openedAt = open.handover.openedAt.atUtc(),
            doctorName = doctorName,
        )

    private fun Delivery.toView(
        versionNumber: Int,
        sentBy: String?,
    ): DeliveryView =
        DeliveryView(
            id = id,
            versionNumber = versionNumber,
            channel = DeliveryChannel.forValue(channel.code),
            lastFour = if (channel == MessageChannel.EMAIL) null else recipient.takeLast(LAST_DIGITS),
            email = if (channel == MessageChannel.EMAIL) EmailAddresses.masked(recipient) else null,
            relationship = relationship,
            language = DeliveryLanguage.forValue(language),
            status = DeliveryStatus.forValue(status.code),
            automatic = automatic,
            queuedAt = queuedAt.atUtc(),
            expiresAt = expiresAt.atUtc(),
            sentBy = sentBy,
            sentAt = sentAt?.atUtc(),
            failedAt = failedAt?.atUtc(),
            openedAt = openedAt?.atUtc(),
            withdrawnAt = withdrawnAt?.atUtc(),
        )

    private companion object {
        const val DELIVER = "reporting.deliveries.create"
        const val DELIVER_TO_DOCTOR = "reporting.doctor-deliveries.create"
        const val PRINT = "reporting.report-prints.create"
        const val LAST_DIGITS = 4
    }
}
