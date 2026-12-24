package com.labos.catalog.internal.app

import com.labos.catalog.internal.CatalogFeatures
import com.labos.catalog.internal.CatalogPermissions
import com.labos.catalog.internal.db.BaseTestRepository
import com.labos.catalog.internal.db.TestRepository
import com.labos.catalog.internal.domain.BaseTest
import com.labos.catalog.internal.domain.TestListing
import com.labos.catalog.internal.domain.TestRecord
import com.labos.catalog.internal.domain.TestVersion
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** What a screen shows of versions: the base test of each parameter, and the name of each person named. */
internal data class TestReferences(
    val baseTests: Map<String, BaseTest>,
    val names: Map<UUID, String>,
    /** The tests reflex rules add, by ID (ADR-112). */
    val reflexTests: Map<UUID, TestListing> = emptyMap(),
)

/** A test as staff see it, with what its versions refer to. */
internal data class TestDetails(
    val record: TestRecord,
    val references: TestReferences,
)

/** One version of a test, with what it refers to. */
internal data class VersionDetails(
    val version: TestVersion,
    val references: TestReferences,
)

/** The lab's tests and their versions, for the catalogue screens (ADR-037). */
@Service
internal class FindTests(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val tests: TestRepository,
    private val baseTests: BaseTestRepository,
    private val staffNames: StaffNames,
) {
    @Transactional(readOnly = true)
    fun list(): List<TestListing> {
        require()
        return tests.listing()
    }

    @Transactional(readOnly = true)
    fun get(id: UUID): TestDetails {
        require()
        return details(tests.record(id) ?: throw ResourceNotFound(ENTITY))
    }

    @Transactional(readOnly = true)
    fun version(
        id: UUID,
        number: Int,
    ): VersionDetails {
        require()
        val version = tests.version(id, number) ?: throw ResourceNotFound(VERSION)
        return VersionDetails(version, references(listOf(version)))
    }

    /** [record] with what its versions refer to, for a use case that has checked its own permission. */
    @Transactional(readOnly = true)
    fun details(record: TestRecord): TestDetails = TestDetails(record, references(listOfNotNull(record.active, record.draft)))

    private fun references(versions: List<TestVersion>): TestReferences {
        val codes = versions.flatMap { version -> version.content.parameters.map { it.baseTest } }.toSet()
        val people = versions.flatMap { listOfNotNull(it.reviewedBy) }.map(::UserId).toSet()
        val reflexTests = versions.flatMap { it.content.parameters }.flatMap { it.reflexes }.map { it.testId }.toSet()
        return TestReferences(
            baseTests.findByCodes(codes),
            staffNames.of(people).mapKeys { (id, _) -> id.value },
            tests.listing(reflexTests).associateBy { it.id },
        )
    }

    private fun require() {
        entitlements.requireReadable(CatalogFeatures.TESTS)
        policy.require(CatalogPermissions.VIEW_TESTS, Purpose.QUALITY)
    }

    private companion object {
        const val ENTITY = "catalog.test"
        const val VERSION = "catalog.test-version"
    }
}
