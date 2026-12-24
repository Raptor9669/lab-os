package com.labos.catalog.internal.app

import com.labos.catalog.internal.CatalogFeatures
import com.labos.catalog.internal.CatalogPermissions
import com.labos.catalog.internal.db.BaseTestRepository
import com.labos.catalog.internal.db.TestMappingRepository
import com.labos.catalog.internal.domain.BaseTest
import com.labos.catalog.internal.domain.MappingStatus
import com.labos.catalog.internal.domain.TestMapping
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** One page of the lab's mappings, each with its base test, and the lab's count in each status. */
internal data class MappingPage(
    val items: List<Pair<TestMapping, BaseTest?>>,
    /** The last lab code on this page, when there may be more. */
    val nextAfter: String?,
    val counts: Map<MappingStatus, Int>,
)

/** Reads the base catalogue and the current lab's mappings for the mapping tool. */
@Service
internal class FindMappings(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val baseTests: BaseTestRepository,
    private val mappings: TestMappingRepository,
) {
    /**
     * One page and the counts, from one snapshot of the database, so the counts always agree with
     * the page even while an import commits between the two reads.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun page(
        status: MappingStatus?,
        afterCode: String?,
        limit: Int,
    ): MappingPage {
        allow()
        // One more than asked shows whether another page follows.
        val found = mappings.page(status, afterCode, limit + 1)
        val items = found.take(limit)
        val tests = baseTests.findByCodes(items.mapNotNull { it.baseTestCode }.toSet())
        return MappingPage(
            items = items.map { it to it.baseTestCode?.let(tests::get) },
            nextAfter = items.lastOrNull()?.labCode?.takeIf { found.size > limit },
            counts = mappings.counts(),
        )
    }

    /** The base test with [code], for a mapping's response. */
    @Transactional(readOnly = true)
    fun baseTest(code: String): BaseTest? = baseTests.findByCodes(listOf(code))[code]

    @Transactional(readOnly = true)
    fun searchBaseTests(
        query: String,
        limit: Int,
    ): List<BaseTest> {
        allow()
        return baseTests.search(query, limit)
    }

    private fun allow() {
        entitlements.requireReadable(CatalogFeatures.TESTS)
        policy.require(CatalogPermissions.VIEW, Purpose.QUALITY)
    }
}
