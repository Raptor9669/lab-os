package com.labos.catalog.internal.web

import com.labos.catalog.internal.CatalogPermissions
import com.labos.catalog.internal.app.FindTests
import com.labos.catalog.internal.app.ManageTests
import com.labos.catalog.internal.app.TestDecision
import com.labos.catalog.internal.domain.TestRecord
import com.labos.catalog.internal.web.api.TestsApi
import com.labos.catalog.internal.web.api.model.NewTest
import com.labos.catalog.internal.web.api.model.Test
import com.labos.catalog.internal.web.api.model.TestList
import com.labos.catalog.internal.web.api.model.TestRetirement
import com.labos.catalog.internal.web.api.model.TestReview
import com.labos.catalog.internal.web.api.model.TestVersionForm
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
import com.labos.catalog.internal.web.api.model.TestVersion as TestVersionView

/**
 * The lab's tests, version by version (contract: contracts/openapi/catalog/catalog.yaml, ADR-037).
 * A test's ETag is the test's version, which every change to it or its draft moves on.
 */
@RestController
internal class TestController(
    private val manageTests: ManageTests,
    private val findTests: FindTests,
    private val idempotency: Idempotency,
) : TestsApi {
    @Requires(CatalogPermissions.VIEW_TESTS, Purpose.QUALITY)
    override fun listTests(): ResponseEntity<TestList> = ResponseEntity.ok(TestList(findTests.list().map { it.toView() }))

    @Requires(CatalogPermissions.EDIT_TESTS, Purpose.QUALITY)
    override fun createTest(
        idempotencyKey: UUID,
        newTest: NewTest,
    ): ResponseEntity<Test> =
        idempotency
            .execute(idempotencyKey, CREATE_OPERATION, newTest) {
                IdempotentResponse.created(findTests.details(manageTests.create(newTest.code, newTest.version.toForm())).toView())
            }.toResponseEntity { test ->
                location(URI.create("$TESTS/${test.id}"))
                eTag(ETags.of(test.version))
            }

    @Requires(CatalogPermissions.VIEW_TESTS, Purpose.QUALITY)
    override fun getTest(testId: UUID): ResponseEntity<Test> = respond(findTests.get(testId).record)

    @Requires(CatalogPermissions.EDIT_TESTS, Purpose.QUALITY)
    override fun saveTestDraft(
        testId: UUID,
        ifMatch: String,
        testVersionForm: TestVersionForm,
    ): ResponseEntity<Test> = respond(manageTests.saveDraft(testId, ETags.expectedVersion(ifMatch), testVersionForm.toForm()))

    @Requires(CatalogPermissions.APPROVE_TESTS, Purpose.QUALITY)
    override fun reviewTestDraft(
        testId: UUID,
        ifMatch: String,
        testReview: TestReview,
    ): ResponseEntity<Test> {
        val decision =
            when (testReview.decision) {
                TestReview.Decision.APPROVE -> TestDecision.Approve(testReview.note, testReview.rangeGapsReason)
                TestReview.Decision.REJECT -> TestDecision.Reject(testReview.note.orEmpty())
            }
        return respond(manageTests.review(testId, ETags.expectedVersion(ifMatch), decision))
    }

    @Requires(CatalogPermissions.EDIT_TESTS, Purpose.QUALITY)
    override fun setTestRetirement(
        testId: UUID,
        ifMatch: String,
        testRetirement: TestRetirement,
    ): ResponseEntity<Test> = respond(manageTests.setRetired(testId, ETags.expectedVersion(ifMatch), testRetirement.retired))

    @Requires(CatalogPermissions.VIEW_TESTS, Purpose.QUALITY)
    override fun getTestVersion(
        testId: UUID,
        versionNumber: Int,
    ): ResponseEntity<TestVersionView> {
        val details = findTests.version(testId, versionNumber)
        return ResponseEntity.ok(details.version.toView(details.references))
    }

    private fun respond(record: TestRecord): ResponseEntity<Test> =
        ResponseEntity.ok().eTag(ETags.of(record.test.version)).body(findTests.details(record).toView())

    private companion object {
        const val TESTS = "/api/v1/catalog/tests"
        const val CREATE_OPERATION = "catalog.test.create"
    }
}
