package com.labos.catalog.internal.web

import com.labos.catalog.internal.CatalogPermissions
import com.labos.catalog.internal.app.ManagePanels
import com.labos.catalog.internal.app.PanelDetails
import com.labos.catalog.internal.domain.TestSetSettings
import com.labos.catalog.internal.domain.TestSetStatus
import com.labos.catalog.internal.web.api.PanelsApi
import com.labos.catalog.internal.web.api.model.NewPanel
import com.labos.catalog.internal.web.api.model.PanelChange
import com.labos.catalog.internal.web.api.model.PanelList
import com.labos.catalog.internal.web.api.model.PanelTest
import com.labos.platform.ETags
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.UUID
import com.labos.catalog.internal.web.api.model.Panel as PanelView
import com.labos.catalog.internal.web.api.model.PanelStatus as PanelStatusView

/**
 * The lab's panels (contract: contracts/openapi/catalog/catalog.yaml, ADR-113). A panel's ETag
 * is its version, which every change moves on.
 */
@RestController
internal class PanelController(
    private val managePanels: ManagePanels,
    private val idempotency: Idempotency,
) : PanelsApi {
    @Requires(CatalogPermissions.VIEW_TESTS, Purpose.QUALITY)
    override fun listPanels(): ResponseEntity<PanelList> = ResponseEntity.ok(PanelList(managePanels.list().map { it.toView() }))

    @Requires(CatalogPermissions.MANAGE_PANELS, Purpose.QUALITY)
    override fun createPanel(
        idempotencyKey: UUID,
        newPanel: NewPanel,
    ): ResponseEntity<PanelView> =
        idempotency
            .execute(idempotencyKey, CREATE_OPERATION, newPanel) {
                IdempotentResponse.created(
                    managePanels.create(newPanel.code, TestSetSettings(newPanel.name, newPanel.testIds)).toView(),
                )
            }.toResponseEntity { made ->
                location(URI.create("$PANELS/${made.id}"))
                eTag(ETags.of(made.version))
            }

    @Requires(CatalogPermissions.VIEW_TESTS, Purpose.QUALITY)
    override fun getPanel(panelId: UUID): ResponseEntity<PanelView> = respond(managePanels.get(panelId))

    @Requires(CatalogPermissions.MANAGE_PANELS, Purpose.QUALITY)
    override fun changePanel(
        panelId: UUID,
        ifMatch: String,
        panelChange: PanelChange,
    ): ResponseEntity<PanelView> =
        respond(
            managePanels.change(
                panelId,
                ETags.expectedVersion(ifMatch),
                TestSetSettings(panelChange.name, panelChange.testIds),
                TestSetStatus.fromCode(panelChange.status.value),
            ),
        )

    private fun respond(details: PanelDetails): ResponseEntity<PanelView> =
        ResponseEntity.ok().eTag(ETags.of(details.labPanel.version)).body(details.toView())

    private companion object {
        const val PANELS = "/api/v1/catalog/panels"
        const val CREATE_OPERATION = "catalog.panel.create"
    }
}

internal fun PanelDetails.toView(): PanelView =
    PanelView(
        id = labPanel.id,
        code = labPanel.code,
        name = labPanel.name,
        status = PanelStatusView.forValue(labPanel.status.code),
        tests = tests.map { PanelTest(testId = it.id, code = it.code, name = it.activeName) },
        orderable = orderable,
        version = labPanel.version,
    )
