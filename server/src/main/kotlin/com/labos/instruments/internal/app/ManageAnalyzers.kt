package com.labos.instruments.internal.app

import com.labos.connect.DeviceMessages
import com.labos.instruments.AnalyzerId
import com.labos.instruments.internal.InstrumentsFeatures
import com.labos.instruments.internal.InstrumentsLimits
import com.labos.instruments.internal.InstrumentsPermissions
import com.labos.instruments.internal.db.AnalyzerMappingRepository
import com.labos.instruments.internal.db.AnalyzerRepository
import com.labos.instruments.internal.domain.Analyzer
import com.labos.instruments.internal.domain.AnalyzerNameTaken
import com.labos.instruments.internal.domain.AnalyzerRetired
import com.labos.instruments.internal.domain.AnalyzerSettings
import com.labos.instruments.internal.domain.AnalyzerStatus
import com.labos.instruments.internal.domain.AnalyzerUnmapped
import com.labos.instruments.internal.domain.DeviceUnavailable
import com.labos.instruments.internal.domain.Link
import com.labos.instruments.internal.domain.ListenPortTaken
import com.labos.instruments.internal.domain.SerialPortTaken
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.DeviceId
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.InvalidInput
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.StaleVersion
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * The lab's analyzers (REQ-INST-005, REQ-INST-009, ADR-043). The lab admin adds them on an active
 * device, within the plan's limit, changes and retires them; a signatory approves an analyzer's
 * interface validation, which takes it live. Every change sends the devices concerned their
 * analyzers, and an analyzer that moves gets its order cache.
 */
@Service
internal class ManageAnalyzers(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val analyzers: AnalyzerRepository,
    private val mappings: AnalyzerMappingRepository,
    private val deviceMessages: DeviceMessages,
    private val devices: AnalyzerDevices,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun add(settings: AnalyzerSettings): Analyzer {
        entitlements.require(InstrumentsFeatures.ANALYZERS)
        policy.require(InstrumentsPermissions.MANAGE_ANALYZERS, Purpose.QUALITY)
        val valid = settings.validated()
        val site = siteOf(valid.deviceId)
        analyzers.lockAnalyzers()
        entitlements.requireRoom(InstrumentsLimits.ANALYZERS, inUse = analyzers.countInUse())
        requireUnique(valid, except = null)
        val analyzer = Analyzer(AnalyzerId(Ids.new()), site, valid, AnalyzerStatus.VALIDATING, liveSince = null, version = 1)
        analyzers.insert(analyzer, clock.nowMicros(), staff())
        recorded("instruments.analyzer.added", analyzer)
        devices.sendSetup(valid.deviceId)
        return analyzer
    }

    /** Changes [id]'s settings. A new device moves it, with its order cache; a new dialect sends it back to validation. */
    @Transactional
    fun change(
        id: AnalyzerId,
        expectedVersion: Int,
        settings: AnalyzerSettings,
    ): Analyzer {
        entitlements.require(InstrumentsFeatures.ANALYZERS)
        policy.require(InstrumentsPermissions.MANAGE_ANALYZERS, Purpose.QUALITY)
        val valid = settings.validated()
        analyzers.lockAnalyzers()
        val analyzer = editable(id, expectedVersion, InstrumentsPermissions.MANAGE_ANALYZERS)
        val changed = analyzer.change(valid, siteOf(valid.deviceId))
        if (changed == analyzer) return analyzer
        requireUnique(valid, except = analyzer.id)
        analyzers.update(changed, clock.nowMicros(), staff())
        recorded("instruments.analyzer.changed", changed)
        devices.sendSetup(valid.deviceId)
        if (valid.deviceId != analyzer.settings.deviceId) {
            devices.sendSetup(analyzer.settings.deviceId)
            devices.sendOrders(changed)
        }
        return changed.copy(version = analyzer.version + 1)
    }

    /** Retires [id]: its device no longer reaches it, and it no longer counts against the plan. */
    @Transactional
    fun retire(
        id: AnalyzerId,
        expectedVersion: Int,
    ): Analyzer {
        policy.require(InstrumentsPermissions.MANAGE_ANALYZERS, Purpose.QUALITY)
        analyzers.lockAnalyzers()
        val analyzer = found(id, InstrumentsPermissions.MANAGE_ANALYZERS)
        if (analyzer.version != expectedVersion) throw StaleVersion()
        if (analyzer.status == AnalyzerStatus.RETIRED) return analyzer
        val retired = analyzer.copy(status = AnalyzerStatus.RETIRED)
        analyzers.update(retired, clock.nowMicros(), staff())
        recorded("instruments.analyzer.retired", retired)
        devices.sendSetup(analyzer.settings.deviceId)
        return retired.copy(version = analyzer.version + 1)
    }

    /**
     * Approves [id]'s interface validation, with its [evidence] (REQ-INST-009): it goes live, and
     * results it sends from now on reach patients.
     */
    @Transactional
    fun approveInterface(
        id: AnalyzerId,
        expectedVersion: Int,
        evidence: String,
    ): Analyzer {
        entitlements.require(InstrumentsFeatures.ANALYZERS)
        policy.require(InstrumentsPermissions.APPROVE_INTERFACES, Purpose.QUALITY)
        val text = evidence.trim()
        if (text.length !in 1..MAX_EVIDENCE) {
            throw InvalidInput(
                "INSTRUMENTS_VALIDATION_INVALID",
                "The validation's evidence is invalid",
                listOf(FieldError("evidence", "Size")),
            )
        }
        val analyzer = editable(id, expectedVersion, InstrumentsPermissions.APPROVE_INTERFACES)
        if (analyzer.status == AnalyzerStatus.LIVE) return analyzer
        if (mappings.approved(listOf(analyzer.id))[analyzer.id].isNullOrEmpty()) throw AnalyzerUnmapped()
        val now = clock.nowMicros()
        val validation = Ids.new()
        analyzers.insertValidation(validation, analyzer.id, text, now, staff())
        val live = analyzer.copy(status = AnalyzerStatus.LIVE, liveSince = now)
        analyzers.update(live, now, staff())
        recorded("instruments.analyzer.interface-approved", live, mapOf("validation" to validation))
        return live.copy(version = analyzer.version + 1)
    }

    /** [id], held still, when the staff member may change it under [permission] at its site, at [expectedVersion], and not retired. */
    private fun editable(
        id: AnalyzerId,
        expectedVersion: Int,
        permission: String,
    ): Analyzer {
        val analyzer = found(id, permission)
        if (analyzer.version != expectedVersion) throw StaleVersion()
        if (analyzer.status == AnalyzerStatus.RETIRED) throw AnalyzerRetired()
        return analyzer
    }

    private fun found(
        id: AnalyzerId,
        permission: String,
    ): Analyzer = analyzers.lockAndFind(id)?.takeIf { policy.allows(permission, it.siteId) } ?: throw ResourceNotFound("analyzer")

    /** The site of [device], which must be an active device at a site the staff member manages analyzers at. */
    private fun siteOf(device: DeviceId): SiteId =
        deviceMessages
            .device(device)
            ?.takeIf { it.active && policy.allows(InstrumentsPermissions.MANAGE_ANALYZERS, it.siteId) }
            ?.siteId
            ?: throw DeviceUnavailable()

    private fun requireUnique(
        settings: AnalyzerSettings,
        except: AnalyzerId?,
    ) {
        if (analyzers.nameTaken(settings.name, except)) throw AnalyzerNameTaken()
        when (val link = settings.link) {
            is Link.Network -> if (link.listens && analyzers.listenPortTaken(settings.deviceId, link.port, except)) throw ListenPortTaken()
            is Link.Serial -> if (analyzers.serialPortTaken(settings.deviceId, link.port, except)) throw SerialPortTaken()
        }
    }

    private fun staff(): UserId = checkNotNull(ActorContext.current().userId) { "Staff manage analyzers" }

    private fun recorded(
        action: String,
        analyzer: Analyzer,
        more: Map<String, Any> = emptyMap(),
    ) {
        auditLog.record(
            AuditEntry(
                action,
                ENTITY,
                analyzer.id.value,
                Purpose.QUALITY,
                detail =
                    mapOf(
                        "site" to analyzer.siteId.value,
                        "device" to analyzer.settings.deviceId.value,
                        "status" to analyzer.status,
                    ) + more,
            ),
        )
    }

    companion object {
        const val ENTITY = "instruments.analyzer"
        const val MAX_EVIDENCE = 2000
    }
}
