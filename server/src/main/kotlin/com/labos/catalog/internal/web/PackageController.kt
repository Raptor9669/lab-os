package com.labos.catalog.internal.web

import com.labos.catalog.internal.CatalogPermissions
import com.labos.catalog.internal.app.ManagePackages
import com.labos.catalog.internal.app.PackageDetails
import com.labos.catalog.internal.domain.PackageSettings
import com.labos.catalog.internal.domain.PackageStatus
import com.labos.catalog.internal.web.api.PackagesApi
import com.labos.catalog.internal.web.api.model.NewPackage
import com.labos.catalog.internal.web.api.model.PackageChange
import com.labos.catalog.internal.web.api.model.PackageList
import com.labos.catalog.internal.web.api.model.PackageTest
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
import com.labos.catalog.internal.web.api.model.Package as PackageView
import com.labos.catalog.internal.web.api.model.PackageStatus as PackageStatusView

/**
 * The lab's packages (contract: contracts/openapi/catalog/catalog.yaml, ADR-052). A package's ETag
 * is its version, which every change moves on.
 */
@RestController
internal class PackageController(
    private val managePackages: ManagePackages,
    private val idempotency: Idempotency,
) : PackagesApi {
    @Requires(CatalogPermissions.VIEW_TESTS, Purpose.QUALITY)
    override fun listPackages(): ResponseEntity<PackageList> = ResponseEntity.ok(PackageList(managePackages.list().map { it.toView() }))

    @Requires(CatalogPermissions.MANAGE_PACKAGES, Purpose.QUALITY)
    override fun createPackage(
        idempotencyKey: UUID,
        newPackage: NewPackage,
    ): ResponseEntity<PackageView> =
        idempotency
            .execute(idempotencyKey, CREATE_OPERATION, newPackage) {
                IdempotentResponse.created(
                    managePackages.create(newPackage.code, PackageSettings(newPackage.name, newPackage.testIds)).toView(),
                )
            }.toResponseEntity { made ->
                location(URI.create("$PACKAGES/${made.id}"))
                eTag(ETags.of(made.version))
            }

    @Requires(CatalogPermissions.VIEW_TESTS, Purpose.QUALITY)
    override fun getPackage(packageId: UUID): ResponseEntity<PackageView> = respond(managePackages.get(packageId))

    @Requires(CatalogPermissions.MANAGE_PACKAGES, Purpose.QUALITY)
    override fun changePackage(
        packageId: UUID,
        ifMatch: String,
        packageChange: PackageChange,
    ): ResponseEntity<PackageView> =
        respond(
            managePackages.change(
                packageId,
                ETags.expectedVersion(ifMatch),
                PackageSettings(packageChange.name, packageChange.testIds),
                PackageStatus.fromCode(packageChange.status.value),
            ),
        )

    private fun respond(details: PackageDetails): ResponseEntity<PackageView> =
        ResponseEntity.ok().eTag(ETags.of(details.labPackage.version)).body(details.toView())

    private companion object {
        const val PACKAGES = "/api/v1/catalog/packages"
        const val CREATE_OPERATION = "catalog.package.create"
    }
}

internal fun PackageDetails.toView(): PackageView =
    PackageView(
        id = labPackage.id,
        code = labPackage.code,
        name = labPackage.name,
        status = PackageStatusView.forValue(labPackage.status.code),
        tests = tests.map { PackageTest(testId = it.id, code = it.code, name = it.activeName) },
        orderable = orderable,
        version = labPackage.version,
    )
