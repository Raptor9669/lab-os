package com.labos.results.internal.web

import com.labos.platform.Department
import com.labos.platform.ETags
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.results.TestResultId
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.app.FindResults
import com.labos.results.internal.app.RecordValue
import com.labos.results.internal.app.SeenTestResult
import com.labos.results.internal.app.ValidateResults
import com.labos.results.internal.app.ValueEntry
import com.labos.results.internal.app.WithdrawValues
import com.labos.results.internal.domain.NotMeasurable
import com.labos.results.internal.domain.RevisionKind
import com.labos.results.internal.domain.TestResult
import com.labos.results.internal.web.api.TestResultsApi
import com.labos.results.internal.web.api.model.EnteredValue
import com.labos.results.internal.web.api.model.NewWithdrawal
import com.labos.results.internal.web.api.model.RepeatKind
import com.labos.results.internal.web.api.model.TestResultDetails
import com.labos.results.internal.web.api.model.TestResultList
import com.labos.results.internal.web.api.model.TestResultStatus
import com.labos.results.internal.web.api.model.ValidationBatch
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.results.internal.domain.TestResultStatus as Status
import com.labos.results.internal.web.api.model.Department as DepartmentView

/**
 * The bench's worklist, each test's values and their technical validation (contract:
 * contracts/openapi/results/results.yaml, ADR-044). A test result's ETag is its version.
 */
@RestController
internal class ResultsController(
    private val findResults: FindResults,
    private val recordValue: RecordValue,
    private val validateResults: ValidateResults,
    private val withdrawValues: WithdrawValues,
) : TestResultsApi {
    @Requires(ResultsPermissions.VIEW, Purpose.CARE)
    override fun listTestResults(
        status: TestResultStatus?,
        sampleId: String?,
        department: DepartmentView?,
    ): ResponseEntity<TestResultList> {
        val listed =
            findResults.worklist(
                status?.let { Status.fromCode(it.value) },
                sampleId,
                department?.let { Department.fromCode(it.value) },
            )
        return ResponseEntity.ok(TestResultList(listed.items.map { it.toSummary() }, more = listed.more))
    }

    @Requires(ResultsPermissions.VIEW, Purpose.CARE)
    override fun getTestResult(testResultId: UUID): ResponseEntity<TestResultDetails> =
        respond(findResults.testResult(TestResultId(testResultId)).let { it.test to it.toDetails() })

    @Requires(ResultsPermissions.RECORD, Purpose.CARE)
    override fun enterValue(
        testResultId: UUID,
        parameterCode: String,
        ifMatch: String,
        enteredValue: EnteredValue,
    ): ResponseEntity<TestResultDetails> =
        detailed(
            recordValue.record(
                TestResultId(testResultId),
                parameterCode,
                ETags.expectedVersion(ifMatch),
                ValueEntry(
                    value = enteredValue.value,
                    reason = enteredValue.reason,
                    kind =
                        when (enteredValue.repeat) {
                            RepeatKind.RERUN -> RevisionKind.RERUN
                            RepeatKind.DILUTION -> RevisionKind.DILUTION
                            null -> RevisionKind.ENTRY
                        },
                    dilutionFactor = enteredValue.dilutionFactor,
                    notMeasurable = enteredValue.notMeasurable?.let { NotMeasurable.fromCode(it.value) },
                ),
            ),
        )

    @Requires(ResultsPermissions.RECORD, Purpose.CARE)
    override fun withdrawValues(
        testResultId: UUID,
        ifMatch: String,
        newWithdrawal: NewWithdrawal,
    ): ResponseEntity<TestResultDetails> =
        detailed(withdrawValues.withdraw(TestResultId(testResultId), ETags.expectedVersion(ifMatch), newWithdrawal.reason))

    @Requires(ResultsPermissions.VALIDATE, Purpose.CARE)
    override fun validateTestResult(
        testResultId: UUID,
        ifMatch: String,
    ): ResponseEntity<TestResultDetails> =
        detailed(
            validateResults.validate(SeenTestResult(TestResultId(testResultId), ETags.expectedVersion(ifMatch))),
        )

    @Requires(ResultsPermissions.VALIDATE, Purpose.CARE)
    override fun validateTestResults(validationBatch: ValidationBatch): ResponseEntity<TestResultList> {
        val validated = validateResults.validateAll(validationBatch.items.map { SeenTestResult(TestResultId(it.testResultId), it.version) })
        return ResponseEntity.ok(TestResultList(findResults.records(validated).map { it.toSummary() }))
    }

    private fun detailed(test: TestResult): ResponseEntity<TestResultDetails> =
        respond(findResults.records(listOf(test)).single().let { it.test to it.toDetails() })

    private fun respond(view: Pair<TestResult, TestResultDetails>): ResponseEntity<TestResultDetails> =
        ResponseEntity.ok().eTag(ETags.of(view.first.version)).body(view.second)
}
