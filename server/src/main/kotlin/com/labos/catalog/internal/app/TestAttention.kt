package com.labos.catalog.internal.app

import com.labos.catalog.internal.CatalogFeatures
import com.labos.catalog.internal.CatalogPermissions
import com.labos.catalog.internal.db.TestRepository
import com.labos.platform.AttentionItem
import com.labos.platform.AttentionKind
import com.labos.platform.AttentionSource
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import org.springframework.stereotype.Component

/** A lab with no approved test can take no order (REQ-PLAT-032, ADR-150). */
@Component
internal class TestAttention(
    private val policy: Policy,
    private val entitlements: Entitlements,
    private val tests: TestRepository,
) : AttentionSource {
    override fun items(): List<AttentionItem> =
        if (policy.allows(CatalogPermissions.EDIT_TESTS) && entitlements.includes(CatalogFeatures.TESTS)) {
            listOf(AttentionItem(AttentionKind.SET_UP_TESTS, if (tests.anyActive()) 0 else 1))
        } else {
            emptyList()
        }
}
