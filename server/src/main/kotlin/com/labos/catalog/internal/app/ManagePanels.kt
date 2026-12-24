package com.labos.catalog.internal.app

import com.labos.catalog.OrderablePanel
import com.labos.catalog.OrderableTest
import com.labos.catalog.PanelId
import com.labos.catalog.Panels
import com.labos.catalog.TestId
import com.labos.catalog.internal.CatalogFeatures
import com.labos.catalog.internal.CatalogPermissions
import com.labos.catalog.internal.db.PanelRepository
import com.labos.catalog.internal.db.TestRepository
import com.labos.catalog.internal.domain.InvalidPanel
import com.labos.catalog.internal.domain.LabPanel
import com.labos.catalog.internal.domain.TestSetRules
import com.labos.catalog.internal.domain.TestSetSettings
import com.labos.catalog.internal.domain.TestSetStatus
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** A panel with each of its tests as the catalogue has it now. */
internal data class PanelDetails(
    val labPanel: LabPanel,
    val tests: List<TestSetMember>,
) {
    /** Active, with every test at an active version. */
    val orderable: Boolean get() = labPanel.status == TestSetStatus.ACTIVE && tests.all { it.activeName != null }
}

/**
 * The lab's panels (REQ-CATL-015, ADR-113): the lab admin makes them, changes their name, tests
 * and status at their version, and retires them, each audited. A panel holds no clinical logic,
 * so the pathologist doesn't approve it. Staff who see the tests see the panels.
 */
@Service
internal class ManagePanels(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val panels: PanelRepository,
    private val members: TestSetMembers,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(): List<PanelDetails> {
        viewing()
        return detailed(panels.findAll())
    }

    @Transactional(readOnly = true)
    fun get(id: UUID): PanelDetails {
        viewing()
        return detailed(listOf(found(id))).single()
    }

    /** Makes a panel with [code] and [settings], active. */
    @Transactional
    fun create(
        code: String,
        settings: TestSetSettings,
    ): PanelDetails {
        managing()
        val checkedCode = TestSetRules.code(code) ?: throw InvalidPanel(listOf(FieldError(TestSetRules.CODE, "Format")))
        val checked = members.checked(settings, ::InvalidPanel)
        val now = clock.nowMicros()
        val made =
            LabPanel(
                id = Ids.new(),
                code = checkedCode,
                name = checked.name,
                tests = checked.tests,
                status = TestSetStatus.ACTIVE,
                version = 0,
                createdAt = now,
                updatedAt = now,
            )
        if (!panels.insert(made, ActorContext.current().userId?.value)) {
            throw InvalidPanel(listOf(FieldError(TestSetRules.CODE, "Taken")))
        }
        recorded("catalog.panel.created", made)
        return detailed(listOf(made)).single()
    }

    /** Changes panel [id]'s [settings] and [status], if it is still at [expectedVersion]. */
    @Transactional
    fun change(
        id: UUID,
        expectedVersion: Int,
        settings: TestSetSettings,
        status: TestSetStatus,
    ): PanelDetails {
        managing()
        val existing = found(id)
        val checked = members.checked(settings, ::InvalidPanel)
        if (existing.version != expectedVersion) throw StaleVersion()
        val now = clock.nowMicros()
        val changed =
            existing.copy(name = checked.name, tests = checked.tests, status = status, version = expectedVersion + 1, updatedAt = now)
        if (!panels.update(changed, expectedVersion, now, ActorContext.current().userId?.value)) throw StaleVersion()
        val retired = status == TestSetStatus.RETIRED && existing.status != TestSetStatus.RETIRED
        recorded(if (retired) "catalog.panel.retired" else "catalog.panel.changed", changed)
        return detailed(listOf(changed)).single()
    }

    private fun detailed(found: List<LabPanel>): List<PanelDetails> {
        val byId = members.of(found.flatMap { it.tests })
        return found.map { labPanel -> PanelDetails(labPanel, labPanel.tests.map(byId::getValue)) }
    }

    private fun viewing() {
        entitlements.requireReadable(CatalogFeatures.TESTS)
        policy.require(CatalogPermissions.VIEW_TESTS, Purpose.QUALITY)
    }

    private fun managing() {
        entitlements.require(CatalogFeatures.TESTS)
        policy.require(CatalogPermissions.MANAGE_PANELS, Purpose.QUALITY)
    }

    private fun found(id: UUID): LabPanel = panels.find(id) ?: throw ResourceNotFound("panel")

    private fun recorded(
        action: String,
        labPanel: LabPanel,
    ) {
        auditLog.record(
            AuditEntry(
                action,
                "catalog.panel",
                labPanel.id,
                Purpose.QUALITY,
                detail =
                    mapOf(
                        "code" to labPanel.code,
                        "name" to labPanel.name,
                        "tests" to labPanel.tests.size,
                        "status" to labPanel.status.code,
                    ),
            ),
        )
    }
}

/** The panels the lab can order, for other modules (catalog's public API). */
@Service
internal class PanelDirectory(
    private val panels: PanelRepository,
    private val tests: TestRepository,
) : Panels {
    /** Those in use whose every test has an active version, with their tests at it. */
    @Transactional(readOnly = true)
    override fun orderable(): List<OrderablePanel> {
        val found = panels.findAll(TestSetStatus.ACTIVE)
        val ids = found.flatMap { it.tests }.distinct()
        val active: Map<TestId, OrderableTest> = if (ids.isEmpty()) emptyMap() else tests.activeVersions(ids).associateBy { it.id }
        return found.mapNotNull { labPanel ->
            labPanel.tests
                .mapNotNull { active[TestId(it)] }
                .takeIf { it.size == labPanel.tests.size }
                ?.let { OrderablePanel(PanelId(labPanel.id), labPanel.code, labPanel.name, it) }
        }
    }
}
