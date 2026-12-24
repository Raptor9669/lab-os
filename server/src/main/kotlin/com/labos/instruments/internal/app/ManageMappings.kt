package com.labos.instruments.internal.app

import com.labos.catalog.TestId
import com.labos.catalog.Tests
import com.labos.instruments.AnalyzerId
import com.labos.instruments.internal.InstrumentsFeatures
import com.labos.instruments.internal.InstrumentsPermissions
import com.labos.instruments.internal.db.AnalyzerMappingRepository
import com.labos.instruments.internal.db.AnalyzerRepository
import com.labos.instruments.internal.domain.Analyzer
import com.labos.instruments.internal.domain.AnalyzerRetired
import com.labos.instruments.internal.domain.AnalyzerStatus
import com.labos.instruments.internal.domain.MappingCodeTaken
import com.labos.instruments.internal.domain.MappingRetired
import com.labos.instruments.internal.domain.MappingStatus
import com.labos.instruments.internal.domain.TestMapping
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.InvalidInput
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** A mapping to draft: the analyzer's [code] for the parameter [parameterCode] of the lab's test [testId]. */
data class NewMapping(
    val code: String,
    val testId: TestId,
    val parameterCode: String,
    /** The unit its values are in when the analyzer sends none; null when it sends one, or nobody knows. */
    val unitWhenNone: String? = null,
    /** How the analyzer writes the parameter's unit, where it isn't as the lab does (ADR-144). */
    val unitSpellings: List<String> = emptyList(),
)

/**
 * The mappings of analyzers' codes to the lab's tests (REQ-INST-006). The lab admin drafts a
 * mapping to a parameter of a test the lab can order, and retires one; a signatory approves it,
 * after which it never changes, and the analyzer's order cache gets the samples it now covers.
 */
@Service
internal class ManageMappings(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val analyzers: AnalyzerRepository,
    private val mappings: AnalyzerMappingRepository,
    private val tests: Tests,
    private val devices: AnalyzerDevices,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun draft(
        analyzerId: AnalyzerId,
        new: NewMapping,
    ): TestMapping {
        entitlements.require(InstrumentsFeatures.ANALYZERS)
        policy.require(InstrumentsPermissions.MANAGE_ANALYZERS, Purpose.QUALITY)
        val code = new.code.trim()
        val parameter = new.parameterCode.trim()
        if (!CODE.matches(code)) invalid("code")
        // Under the analyzer's lock, so two mappings of one code can't both pass.
        val analyzer = analyzerOf(analyzerId, InstrumentsPermissions.MANAGE_ANALYZERS)
        if (analyzer.status == AnalyzerStatus.RETIRED) throw AnalyzerRetired()
        val test = tests.approved(listOf(new.testId))[new.testId] ?: invalid("testId")
        val measured = tests.versions(listOf(test.versionId))[test.versionId]?.parameters.orEmpty().firstOrNull { it.code == parameter }
        if (measured == null) invalid("parameterCode")
        // Lab OS converts no units, so a value without one can only be vouched for in the parameter's own (ADR-127).
        if (new.unitWhenNone != null && new.unitWhenNone != measured.unit) invalid("unitWhenNone")
        val spellings = spellings(new.unitSpellings, measured.unit)
        if (mappings.codeTaken(analyzer.id, code, new.testId)) throw MappingCodeTaken()
        val mapping =
            TestMapping(
                id = Ids.new(),
                analyzerId = analyzer.id,
                code = code,
                testId = new.testId,
                parameterCode = parameter,
                unitWhenNone = new.unitWhenNone,
                unit = measured.unit,
                unitSpellings = spellings,
                status = MappingStatus.DRAFT,
                createdAt = clock.nowMicros(),
                approvedAt = null,
                retiredAt = null,
                version = 1,
            )
        mappings.insert(mapping, staff())
        recorded("instruments.mapping.drafted", mapping)
        return mapping
    }

    /** Approves the draft [id]: from now on it maps the analyzer's results and order cache. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Int,
    ): TestMapping {
        entitlements.require(InstrumentsFeatures.ANALYZERS)
        policy.require(InstrumentsPermissions.APPROVE_MAPPINGS, Purpose.QUALITY)
        val (mapping, analyzer) = found(id, expectedVersion, InstrumentsPermissions.APPROVE_MAPPINGS)
        if (mapping.status == MappingStatus.APPROVED) return mapping
        if (mapping.status == MappingStatus.RETIRED) throw MappingRetired()
        if (analyzer.status == AnalyzerStatus.RETIRED) throw AnalyzerRetired()
        val now = clock.nowMicros()
        mappings.approve(mapping.id, now, staff())
        val approved = mapping.copy(status = MappingStatus.APPROVED, approvedAt = now, version = mapping.version + 1)
        recorded("instruments.mapping.approved", approved)
        devices.sendOrders(analyzer)
        return approved
    }

    /** Retires [id]: the analyzer's code no longer maps to the test, and a new mapping may take the code. */
    @Transactional
    fun retire(
        id: UUID,
        expectedVersion: Int,
    ): TestMapping {
        policy.require(InstrumentsPermissions.MANAGE_ANALYZERS, Purpose.QUALITY)
        val (mapping) = found(id, expectedVersion, InstrumentsPermissions.MANAGE_ANALYZERS)
        if (mapping.status == MappingStatus.RETIRED) return mapping
        val now = clock.nowMicros()
        mappings.retire(mapping.id, now, staff())
        val retired = mapping.copy(status = MappingStatus.RETIRED, retiredAt = now, version = mapping.version + 1)
        recorded("instruments.mapping.retired", retired)
        return retired
    }

    /** Mapping [id] held still, with its analyzer, when the staff member may act under [permission] at its site, at [expectedVersion]. */
    private fun found(
        id: UUID,
        expectedVersion: Int,
        permission: String,
    ): Pair<TestMapping, Analyzer> {
        val mapping = mappings.lockAndFind(id) ?: throw ResourceNotFound("mapping")
        val analyzer =
            analyzers.find(mapping.analyzerId)?.takeIf { policy.allows(permission, it.siteId) } ?: throw ResourceNotFound("mapping")
        if (mapping.version != expectedVersion) throw StaleVersion()
        return mapping to analyzer
    }

    private fun analyzerOf(
        id: AnalyzerId,
        permission: String,
    ): Analyzer = analyzers.lockAndFind(id)?.takeIf { policy.allows(permission, it.siteId) } ?: throw ResourceNotFound("analyzer")

    /** [given] tidied, each once and none [unit] itself, or a refusal: a parameter with no unit has no spellings of it. */
    private fun spellings(
        given: List<String>,
        unit: String?,
    ): List<String> {
        val kept = given.map { it.trim() }.distinct().filter { it != unit }
        val valid = kept.size <= TestMapping.MAX_SPELLINGS && kept.all { SPELLING.matches(it) }
        if (!valid || (unit == null && kept.isNotEmpty())) invalid("unitSpellings")
        return kept
    }

    private fun invalid(field: String): Nothing =
        throw InvalidInput("INSTRUMENTS_MAPPING_INVALID", "The mapping is invalid", listOf(FieldError(field, "Format")))

    private fun staff(): UserId = checkNotNull(ActorContext.current().userId) { "Staff manage mappings" }

    private fun recorded(
        action: String,
        mapping: TestMapping,
    ) {
        auditLog.record(
            AuditEntry(
                action,
                ENTITY,
                mapping.id,
                Purpose.QUALITY,
                detail =
                    mapOf(
                        "analyzer" to mapping.analyzerId.value,
                        "test" to mapping.testId.value,
                        "status" to mapping.status,
                    ),
            ),
        )
    }

    private companion object {
        const val ENTITY = "instruments.test-mapping"

        /** An analyzer's test code: printable, without the ASTM delimiters, at most [TestMapping.MAX_CODE] long. */
        val CODE = Regex("""^[^|\\^&\p{Cntrl}]{1,${TestMapping.MAX_CODE}}$""")

        /** A unit as an analyzer writes it. */
        val SPELLING = Regex("""^[^\p{Cntrl}]{1,${TestMapping.MAX_SPELLING}}$""")
    }
}
