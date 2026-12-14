package com.labos.catalog.internal.web

import com.labos.catalog.internal.CatalogPermissions
import com.labos.catalog.internal.app.FindMappings
import com.labos.catalog.internal.app.ImportTestList
import com.labos.catalog.internal.app.MappingDecision
import com.labos.catalog.internal.app.ReviewMappings
import com.labos.catalog.internal.domain.InvalidMappingCursor
import com.labos.catalog.internal.domain.MappingStatus
import com.labos.catalog.internal.domain.TestMapping
import com.labos.catalog.internal.web.api.BaseTestsApi
import com.labos.catalog.internal.web.api.TestMappingsApi
import com.labos.catalog.internal.web.api.model.BaseTestList
import com.labos.catalog.internal.web.api.model.MappingCounts
import com.labos.catalog.internal.web.api.model.MappingProposal
import com.labos.catalog.internal.web.api.model.MappingReview
import com.labos.catalog.internal.web.api.model.TestListImport
import com.labos.catalog.internal.web.api.model.TestListImportSummary
import com.labos.catalog.internal.web.api.model.TestMappingPage
import com.labos.platform.ETags
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.Base64
import java.util.UUID
import com.labos.catalog.internal.web.api.model.MappingStatus as MappingStatusView
import com.labos.catalog.internal.web.api.model.TestMapping as TestMappingView

/** The base catalogue and the mapping tool (contract: contracts/openapi/catalog/catalog.yaml). */
@RestController
internal class CatalogController(
    private val importTestList: ImportTestList,
    private val reviewMappings: ReviewMappings,
    private val findMappings: FindMappings,
    private val idempotency: Idempotency,
) : BaseTestsApi,
    TestMappingsApi {
    @Requires(CatalogPermissions.VIEW, Purpose.QUALITY)
    override fun searchBaseTests(
        query: String,
        limit: Int,
    ): ResponseEntity<BaseTestList> = ResponseEntity.ok(BaseTestList(findMappings.searchBaseTests(query, limit).map { it.toView() }))

    @Requires(CatalogPermissions.IMPORT, Purpose.QUALITY)
    override fun importTestList(
        idempotencyKey: UUID,
        testListImport: TestListImport,
    ): ResponseEntity<TestListImportSummary> =
        idempotency
            .execute(idempotencyKey, IMPORT_OPERATION, testListImport) {
                val result = importTestList.import(testListImport.csv)
                IdempotentResponse.ok(TestListImportSummary(result.added, result.renamed, result.unchanged, result.suggested))
            }.toResponseEntity()

    @Requires(CatalogPermissions.VIEW, Purpose.QUALITY)
    override fun listTestMappings(
        status: MappingStatusView?,
        cursor: String?,
        limit: Int,
    ): ResponseEntity<TestMappingPage> {
        val page = findMappings.page(status?.let { MappingStatus.fromCode(it.value) }, cursor?.let(::decodeCursor), limit)
        val counts = page.counts
        return ResponseEntity.ok(
            TestMappingPage(
                items = page.items.map { (mapping, baseTest) -> mapping.toView(baseTest) },
                counts =
                    MappingCounts(
                        unmapped = counts.getValue(MappingStatus.UNMAPPED),
                        proposed = counts.getValue(MappingStatus.PROPOSED),
                        approved = counts.getValue(MappingStatus.APPROVED),
                        rejected = counts.getValue(MappingStatus.REJECTED),
                    ),
                nextCursor = page.nextAfter?.let(::encodeCursor),
            ),
        )
    }

    @Requires(CatalogPermissions.PROPOSE, Purpose.QUALITY)
    override fun proposeTestMapping(
        mappingId: UUID,
        ifMatch: String,
        mappingProposal: MappingProposal,
    ): ResponseEntity<TestMappingView> =
        respond(reviewMappings.propose(mappingId, ETags.expectedVersion(ifMatch), mappingProposal.baseTestCode))

    @Requires(CatalogPermissions.APPROVE, Purpose.QUALITY)
    override fun reviewTestMapping(
        mappingId: UUID,
        ifMatch: String,
        mappingReview: MappingReview,
    ): ResponseEntity<TestMappingView> {
        val decision =
            when (mappingReview.decision) {
                MappingReview.Decision.APPROVE -> MappingDecision.Approve(mappingReview.note)
                MappingReview.Decision.REJECT -> MappingDecision.Reject(mappingReview.note.orEmpty())
            }
        return respond(reviewMappings.review(mappingId, ETags.expectedVersion(ifMatch), decision))
    }

    private fun respond(mapping: TestMapping): ResponseEntity<TestMappingView> =
        ResponseEntity
            .ok()
            .eTag(ETags.of(mapping.version))
            .body(mapping.toView(mapping.baseTestCode?.let(findMappings::baseTest)))

    private fun encodeCursor(labCode: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(labCode.toByteArray())

    private fun decodeCursor(cursor: String): String =
        try {
            String(Base64.getUrlDecoder().decode(cursor)).takeIf { it.isNotEmpty() && it.length <= TestMapping.MAX_CODE }
        } catch (_: IllegalArgumentException) {
            null
        } ?: throw InvalidMappingCursor()

    private companion object {
        const val IMPORT_OPERATION = "catalog.test-list.import"
    }
}
