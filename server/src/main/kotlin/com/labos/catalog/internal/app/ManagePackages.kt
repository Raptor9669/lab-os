package com.labos.catalog.internal.app

import com.labos.catalog.OrderablePackage
import com.labos.catalog.OrderableTest
import com.labos.catalog.PackageId
import com.labos.catalog.Packages
import com.labos.catalog.TestId
import com.labos.catalog.internal.CatalogFeatures
import com.labos.catalog.internal.CatalogPermissions
import com.labos.catalog.internal.db.PackageRepository
import com.labos.catalog.internal.db.TestRepository
import com.labos.catalog.internal.domain.InvalidPackage
import com.labos.catalog.internal.domain.LabPackage
import com.labos.catalog.internal.domain.PackageRules
import com.labos.catalog.internal.domain.PackageSettings
import com.labos.catalog.internal.domain.PackageStatus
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

/** A test of a package, by its code, with its active version's name; null when it has none, so the package can't be ordered. */
internal data class PackageMember(
    val id: UUID,
    val code: String,
    val activeName: String?,
)

/** A package with each of its tests as the catalogue has it now. */
internal data class PackageDetails(
    val labPackage: LabPackage,
    val tests: List<PackageMember>,
) {
    /** Active, with every test at an active version. */
    val orderable: Boolean get() = labPackage.status == PackageStatus.ACTIVE && tests.all { it.activeName != null }
}

/**
 * The lab's packages (REQ-CATL-007, ADR-052): the lab admin makes them, changes their name, tests
 * and status at their version, and retires them, each audited. A package holds no clinical logic,
 * so the pathologist doesn't approve it. Staff who see the tests see the packages.
 */
@Service
internal class ManagePackages(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val packages: PackageRepository,
    private val tests: TestRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(): List<PackageDetails> {
        viewing()
        return detailed(packages.findAll())
    }

    @Transactional(readOnly = true)
    fun get(id: UUID): PackageDetails {
        viewing()
        return detailed(listOf(found(id))).single()
    }

    /** Makes a package with [code] and [settings], active. */
    @Transactional
    fun create(
        code: String,
        settings: PackageSettings,
    ): PackageDetails {
        managing()
        val checkedCode = PackageRules.code(code) ?: throw InvalidPackage(listOf(FieldError(PackageRules.CODE, "Format")))
        val checked = checkedSettings(settings)
        val now = clock.nowMicros()
        val made =
            LabPackage(
                id = Ids.new(),
                code = checkedCode,
                name = checked.name,
                tests = checked.tests,
                status = PackageStatus.ACTIVE,
                version = 0,
                createdAt = now,
                updatedAt = now,
            )
        if (!packages.insert(made, ActorContext.current().userId?.value)) {
            throw InvalidPackage(listOf(FieldError(PackageRules.CODE, "Taken")))
        }
        recorded("catalog.package.created", made)
        return detailed(listOf(made)).single()
    }

    /** Changes package [id]'s [settings] and [status], if it is still at [expectedVersion]. */
    @Transactional
    fun change(
        id: UUID,
        expectedVersion: Int,
        settings: PackageSettings,
        status: PackageStatus,
    ): PackageDetails {
        managing()
        val existing = found(id)
        val checked = checkedSettings(settings)
        if (existing.version != expectedVersion) throw StaleVersion()
        val now = clock.nowMicros()
        val changed =
            existing.copy(name = checked.name, tests = checked.tests, status = status, version = expectedVersion + 1, updatedAt = now)
        if (!packages.update(changed, expectedVersion, now, ActorContext.current().userId?.value)) throw StaleVersion()
        val retired = status == PackageStatus.RETIRED && existing.status != PackageStatus.RETIRED
        recorded(if (retired) "catalog.package.retired" else "catalog.package.changed", changed)
        return detailed(listOf(changed)).single()
    }

    private fun checkedSettings(settings: PackageSettings): PackageSettings {
        val orderable = if (settings.tests.isEmpty()) emptySet() else tests.activeVersions(settings.tests.distinct()).map { it.id.value }
        return PackageRules.checked(settings, orderable.toSet())
    }

    private fun detailed(found: List<LabPackage>): List<PackageDetails> {
        val ids = found.flatMap { it.tests }.distinct()
        if (ids.isEmpty()) return found.map { PackageDetails(it, emptyList()) }
        val codes = tests.codes(ids)
        val active = tests.activeVersions(ids).associateBy { it.id.value }
        return found.map { labPackage ->
            PackageDetails(
                labPackage,
                labPackage.tests.map { id -> PackageMember(id, codes[id].orEmpty(), active[id]?.name) },
            )
        }
    }

    private fun viewing() {
        entitlements.require(CatalogFeatures.TESTS)
        policy.require(CatalogPermissions.VIEW_TESTS, Purpose.QUALITY)
    }

    private fun managing() {
        entitlements.require(CatalogFeatures.TESTS)
        policy.require(CatalogPermissions.MANAGE_PACKAGES, Purpose.QUALITY)
    }

    private fun found(id: UUID): LabPackage = packages.find(id) ?: throw ResourceNotFound("package")

    private fun recorded(
        action: String,
        labPackage: LabPackage,
    ) {
        auditLog.record(
            AuditEntry(
                action,
                "catalog.package",
                labPackage.id,
                Purpose.QUALITY,
                detail =
                    mapOf(
                        "code" to labPackage.code,
                        "name" to labPackage.name,
                        "tests" to labPackage.tests.size,
                        "status" to labPackage.status.code,
                    ),
            ),
        )
    }
}

/** The packages the lab can order, for other modules (catalog's public API). */
@Service
internal class PackageDirectory(
    private val packages: PackageRepository,
    private val tests: TestRepository,
) : Packages {
    @Transactional(readOnly = true)
    override fun orderable(): List<OrderablePackage> = orderableOf(packages.findAll(PackageStatus.ACTIVE)).sortedBy { it.code }

    @Transactional(readOnly = true)
    override fun orderable(ids: Collection<PackageId>): Map<PackageId, OrderablePackage> =
        if (ids.isEmpty()) emptyMap() else orderableOf(packages.findActive(ids.map { it.value })).associateBy { it.id }

    /** Of [found], those whose every test has an active version, with their tests at it. */
    private fun orderableOf(found: List<LabPackage>): List<OrderablePackage> {
        val ids = found.flatMap { it.tests }.distinct()
        val active: Map<TestId, OrderableTest> = if (ids.isEmpty()) emptyMap() else tests.activeVersions(ids).associateBy { it.id }
        return found.mapNotNull { labPackage ->
            val orderable = labPackage.tests.mapNotNull { active[TestId(it)] }
            if (orderable.size ==
                labPackage.tests.size
            ) {
                OrderablePackage(PackageId(labPackage.id), labPackage.code, labPackage.name, orderable)
            } else {
                null
            }
        }
    }
}
