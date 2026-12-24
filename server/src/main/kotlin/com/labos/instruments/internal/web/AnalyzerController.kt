package com.labos.instruments.internal.web

import com.labos.instruments.AnalyzerId
import com.labos.instruments.InstrumentResultId
import com.labos.instruments.internal.InstrumentsPermissions
import com.labos.instruments.internal.app.FindAnalyzers
import com.labos.instruments.internal.app.ManageAnalyzers
import com.labos.instruments.internal.app.ManageMappings
import com.labos.instruments.internal.app.ResolveUnmatchedResults
import com.labos.instruments.internal.domain.Analyzer
import com.labos.instruments.internal.domain.TestMapping
import com.labos.instruments.internal.web.api.AnalyzersApi
import com.labos.instruments.internal.web.api.MessagesApi
import com.labos.instruments.internal.web.api.TestMappingsApi
import com.labos.instruments.internal.web.api.model.AnalyzerDetails
import com.labos.instruments.internal.web.api.model.AnalyzerList
import com.labos.instruments.internal.web.api.model.AnalyzerMessageList
import com.labos.instruments.internal.web.api.model.InstrumentResult
import com.labos.instruments.internal.web.api.model.InterfaceValidation
import com.labos.instruments.internal.web.api.model.NewTestMapping
import com.labos.instruments.internal.web.api.model.ResultAssignment
import com.labos.instruments.internal.web.api.model.ResultDismissal
import com.labos.instruments.internal.web.api.model.UnmatchedResultList
import com.labos.platform.ETags
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.instruments.internal.web.api.model.Analyzer as AnalyzerView
import com.labos.instruments.internal.web.api.model.AnalyzerSettings as AnalyzerSettingsView
import com.labos.instruments.internal.web.api.model.TestMapping as TestMappingView

/**
 * The lab's analyzers, their mappings and what they sent (contract:
 * contracts/openapi/instruments/instruments.yaml, ADR-043). An analyzer's and a mapping's ETag is
 * its version.
 */
@RestController
internal class AnalyzerController(
    private val manageAnalyzers: ManageAnalyzers,
    private val manageMappings: ManageMappings,
    private val findAnalyzers: FindAnalyzers,
    private val resolveUnmatched: ResolveUnmatchedResults,
    private val idempotency: Idempotency,
) : AnalyzersApi,
    TestMappingsApi,
    MessagesApi {
    @Requires(InstrumentsPermissions.VIEW_ANALYZERS, Purpose.QUALITY)
    override fun listAnalyzers(): ResponseEntity<AnalyzerList> =
        ResponseEntity.ok(
            AnalyzerList(
                findAnalyzers.analyzers().map {
                    it.toView()
                },
            ),
        )

    @Requires(InstrumentsPermissions.MANAGE_ANALYZERS, Purpose.QUALITY)
    override fun addAnalyzer(
        idempotencyKey: UUID,
        analyzerSettings: AnalyzerSettingsView,
    ): ResponseEntity<AnalyzerView> =
        idempotency
            .execute(idempotencyKey, ADD_ANALYZER, analyzerSettings) {
                IdempotentResponse.created(manageAnalyzers.add(analyzerSettings.toSettings()).toView())
            }.toResponseEntity { analyzer -> eTag(ETags.of(analyzer.version)) }

    @Requires(InstrumentsPermissions.VIEW_ANALYZERS, Purpose.QUALITY)
    override fun getAnalyzer(analyzerId: UUID): ResponseEntity<AnalyzerDetails> {
        val details = findAnalyzers.analyzer(AnalyzerId(analyzerId))
        return ResponseEntity
            .ok()
            .eTag(ETags.of(details.analyzer.version))
            .body(AnalyzerDetails(details.analyzer.toView(), details.mappings.map { it.toView() }))
    }

    @Requires(InstrumentsPermissions.MANAGE_ANALYZERS, Purpose.QUALITY)
    override fun changeAnalyzer(
        analyzerId: UUID,
        ifMatch: String,
        analyzerSettings: AnalyzerSettingsView,
    ): ResponseEntity<AnalyzerView> =
        respond(manageAnalyzers.change(AnalyzerId(analyzerId), ETags.expectedVersion(ifMatch), analyzerSettings.toSettings()))

    @Requires(InstrumentsPermissions.MANAGE_ANALYZERS, Purpose.QUALITY)
    override fun retireAnalyzer(
        analyzerId: UUID,
        ifMatch: String,
    ): ResponseEntity<AnalyzerView> = respond(manageAnalyzers.retire(AnalyzerId(analyzerId), ETags.expectedVersion(ifMatch)))

    @Requires(InstrumentsPermissions.APPROVE_INTERFACES, Purpose.QUALITY)
    override fun approveInterfaceValidation(
        analyzerId: UUID,
        ifMatch: String,
        interfaceValidation: InterfaceValidation,
    ): ResponseEntity<AnalyzerView> =
        respond(manageAnalyzers.approveInterface(AnalyzerId(analyzerId), ETags.expectedVersion(ifMatch), interfaceValidation.evidence))

    @Requires(InstrumentsPermissions.MANAGE_ANALYZERS, Purpose.QUALITY)
    override fun draftTestMapping(
        analyzerId: UUID,
        idempotencyKey: UUID,
        newTestMapping: NewTestMapping,
    ): ResponseEntity<TestMappingView> =
        idempotency
            .execute(idempotencyKey, DRAFT_MAPPING, mapOf("analyzerId" to analyzerId, "mapping" to newTestMapping)) {
                IdempotentResponse.created(manageMappings.draft(AnalyzerId(analyzerId), newTestMapping.toNew()).toView())
            }.toResponseEntity { mapping -> eTag(ETags.of(mapping.version)) }

    @Requires(InstrumentsPermissions.APPROVE_MAPPINGS, Purpose.QUALITY)
    override fun approveTestMapping(
        mappingId: UUID,
        ifMatch: String,
    ): ResponseEntity<TestMappingView> = respond(manageMappings.approve(mappingId, ETags.expectedVersion(ifMatch)))

    @Requires(InstrumentsPermissions.MANAGE_ANALYZERS, Purpose.QUALITY)
    override fun retireTestMapping(
        mappingId: UUID,
        ifMatch: String,
    ): ResponseEntity<TestMappingView> = respond(manageMappings.retire(mappingId, ETags.expectedVersion(ifMatch)))

    @Requires(InstrumentsPermissions.VIEW_MESSAGES)
    override fun listAnalyzerMessages(analyzerId: UUID): ResponseEntity<AnalyzerMessageList> =
        ResponseEntity.ok(AnalyzerMessageList(findAnalyzers.messages(AnalyzerId(analyzerId)).map { it.toView() }))

    @Requires(InstrumentsPermissions.VIEW_MESSAGES)
    override fun listUnmatchedResults(): ResponseEntity<UnmatchedResultList> =
        findAnalyzers.unmatched().let { listed ->
            ResponseEntity.ok(UnmatchedResultList(listed.items.map { it.toView() }, listed.more))
        }

    @Requires(InstrumentsPermissions.RESOLVE_RESULTS, Purpose.CARE)
    override fun assignUnmatchedResult(
        resultId: UUID,
        resultAssignment: ResultAssignment,
    ): ResponseEntity<InstrumentResult> =
        ResponseEntity.ok(
            resolveUnmatched.assign(InstrumentResultId(resultId), resultAssignment.sampleId).toView(),
        )

    @Requires(InstrumentsPermissions.RESOLVE_RESULTS, Purpose.CARE)
    override fun dismissUnmatchedResult(
        resultId: UUID,
        resultDismissal: ResultDismissal,
    ): ResponseEntity<InstrumentResult> =
        ResponseEntity.ok(
            resolveUnmatched.dismiss(InstrumentResultId(resultId), resultDismissal.reason).toView(),
        )

    private fun respond(analyzer: Analyzer): ResponseEntity<AnalyzerView> =
        ResponseEntity.ok().eTag(ETags.of(analyzer.version)).body(analyzer.toView())

    private fun respond(mapping: TestMapping): ResponseEntity<TestMappingView> =
        ResponseEntity.ok().eTag(ETags.of(mapping.version)).body(mapping.toView())

    private companion object {
        const val ADD_ANALYZER = "instruments.analyzers.add"
        const val DRAFT_MAPPING = "instruments.test-mappings.draft"
    }
}
