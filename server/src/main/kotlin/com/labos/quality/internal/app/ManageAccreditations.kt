package com.labos.quality.internal.app

import com.labos.catalog.TestId
import com.labos.catalog.Tests
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.FileKind
import com.labos.platform.FileStore
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.RetentionSchedule
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.StaleVersion
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.quality.internal.QualityFeatures
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.db.AccreditationRepository
import com.labos.quality.internal.domain.Accreditation
import com.labos.quality.internal.domain.AccreditationExists
import com.labos.quality.internal.domain.InvalidAccreditation
import com.labos.quality.internal.domain.SymbolImage
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.HexFormat
import java.util.UUID

/** A site's accreditation, or its renewal, as staff entered it. */
internal data class AccreditationForm(
    val certificateNumber: String,
    val validFrom: LocalDate,
    val validUntil: LocalDate,
)

/**
 * Keeping the lab's NABL accreditations (REQ-QUAL-007, REQ-QUAL-008, ADR-084), by the quality
 * manager and the lab admin, for the sites they work at: the certificate and its dates, the symbol,
 * suspension and the scope. Every change is audited, and each but the first is made at the version
 * seen.
 */
@Service
internal class ManageAccreditations(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val tests: Tests,
    private val accreditations: AccreditationRepository,
    private val files: FileStore,
    private val retention: RetentionSchedule,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun add(
        siteId: SiteId,
        form: AccreditationForm,
    ): Accreditation {
        entitlements.require(QualityFeatures.ACCREDITATION)
        policy.require(QualityPermissions.MANAGE_ACCREDITATIONS, Purpose.QUALITY, siteId)
        sites.find(siteId) ?: throw ResourceNotFound("site")
        check(form)
        if (accreditations.existsFor(siteId)) throw AccreditationExists()
        val accreditation =
            Accreditation(
                id = Ids.new(),
                siteId = siteId,
                certificateNumber = form.certificateNumber.trim(),
                validFrom = form.validFrom,
                validUntil = form.validUntil,
                symbol = null,
                suspension = null,
                updatedAt = clock.nowMicros(),
                version = 1,
            )
        accreditations.insert(accreditation, actor())
        audit("quality.accreditation.added", accreditation.id, mapOf("site" to siteId.value, "validUntil" to form.validUntil.toString()))
        return accreditation
    }

    /** Renews or corrects accreditation [id], seen at [version]: its certificate number and dates. */
    @Transactional
    fun change(
        id: UUID,
        version: Int,
        form: AccreditationForm,
    ): Accreditation {
        check(form)
        val accreditation = locked(id, version)
        val changed =
            accreditation.copy(certificateNumber = form.certificateNumber.trim(), validFrom = form.validFrom, validUntil = form.validUntil)
        save(changed, "quality.accreditation.changed", mapOf("validUntil" to form.validUntil.toString()))
        return reread(id)
    }

    /** Keeps [content] as accreditation [id]'s symbol, seen at [version]: a PNG within [SymbolImage]'s limits. */
    @Transactional
    fun uploadSymbol(
        id: UUID,
        version: Int,
        content: ByteArray,
    ): Accreditation {
        SymbolImage.problem(content)?.let { throw InvalidAccreditation(listOf(it)) }
        val accreditation = locked(id, version)
        val sha256 = MessageDigest.getInstance("SHA-256").digest(content)
        val now = clock.nowMicros()
        val retainUntil = now.atOffset(ZoneOffset.UTC).plus(retention.keptFor(RETENTION_KEY)).toInstant()
        val name = "${accreditation.id}-${HexFormat.of().formatHex(sha256, 0, NAME_HASH_BYTES)}.png"
        val file = files.store(SYMBOLS, name, content, retainUntil)
        save(
            accreditation.copy(symbol = Accreditation.Symbol(file, sha256)),
            "quality.accreditation.symbol-uploaded",
            mapOf("bytes" to content.size),
        )
        return reread(id)
    }

    /** Suspends accreditation [id], seen at [version], for [reason]: no report claims it until lifted. */
    @Transactional
    fun suspend(
        id: UUID,
        version: Int,
        reason: String,
    ): Accreditation {
        val kept = reason.trim()
        if (kept.isEmpty() || kept.length > Accreditation.MAX_REASON || kept.any(Char::isISOControl)) {
            throw InvalidAccreditation(listOf(FieldError("reason", "Size")))
        }
        val accreditation = locked(id, version)
        if (accreditation.suspension != null) return accreditation
        val suspension = Accreditation.Suspension(clock.nowMicros(), actor(), kept)
        save(accreditation.copy(suspension = suspension), "quality.accreditation.suspended")
        return reread(id)
    }

    /** Lifts accreditation [id]'s suspension, seen at [version]. */
    @Transactional
    fun lift(
        id: UUID,
        version: Int,
    ): Accreditation {
        val accreditation = locked(id, version)
        if (accreditation.suspension == null) return accreditation
        save(accreditation.copy(suspension = null), "quality.accreditation.suspension-lifted")
        return reread(id)
    }

    /** Makes accreditation [id]'s scope [testIds], seen at [version]: each one of the lab's tests it can order. */
    @Transactional
    fun setScope(
        id: UUID,
        version: Int,
        testIds: Set<TestId>,
    ): Accreditation {
        if (testIds.size > MAX_SCOPE) throw InvalidAccreditation(listOf(FieldError("testIds", "Size")))
        val accreditation = locked(id, version)
        if (!tests.orderable(testIds).keys.containsAll(testIds)) throw InvalidAccreditation(listOf(FieldError("testIds", "Unknown")))
        val before = accreditations.scope(id)
        val now = clock.nowMicros()
        accreditations.setScope(id, testIds, now, actor())
        save(
            accreditation,
            "quality.accreditation.scope-changed",
            mapOf(
                "added" to (testIds - before).size,
                "removed" to (before - testIds).size,
            ),
        )
        return reread(id)
    }

    /** Accreditation [id], locked, if the staff member keeps accreditations at its site and saw [version]. */
    private fun locked(
        id: UUID,
        version: Int,
    ): Accreditation {
        entitlements.require(QualityFeatures.ACCREDITATION)
        policy.require(QualityPermissions.MANAGE_ACCREDITATIONS, Purpose.QUALITY)
        val accreditation =
            accreditations.lock(id)?.takeIf { policy.allows(QualityPermissions.MANAGE_ACCREDITATIONS, it.siteId) }
                ?: throw ResourceNotFound("accreditation")
        if (accreditation.version != version) throw StaleVersion()
        return accreditation
    }

    private fun save(
        accreditation: Accreditation,
        action: String,
        detail: Map<String, Any?> = emptyMap(),
    ) {
        accreditations.update(accreditation, clock.nowMicros(), actor())
        audit(action, accreditation.id, detail + ("site" to accreditation.siteId.value))
    }

    private fun reread(id: UUID): Accreditation = checkNotNull(accreditations.find(id)) { "An accreditation just saved is there" }

    private fun check(form: AccreditationForm) {
        val errors =
            buildList {
                if (!Accreditation.CERTIFICATE.matches(form.certificateNumber.trim())) add(FieldError("certificateNumber", "Pattern"))
                if (form.validUntil < form.validFrom) add(FieldError("validUntil", "Order"))
            }
        if (errors.isNotEmpty()) throw InvalidAccreditation(errors)
    }

    private fun audit(
        action: String,
        id: UUID,
        detail: Map<String, Any?>,
    ) {
        auditLog.record(AuditEntry(action, ACCREDITATION, id, Purpose.QUALITY, detail))
    }

    private fun actor(): UserId = checkNotNull(ActorContext.current().userId) { "Staff keep accreditations" }

    companion object {
        const val ACCREDITATION = "quality.accreditation"

        /** The symbol prints on reports, so it is kept as long as they are (ADR-058). */
        const val RETENTION_KEY = "reports"

        /** The lab's tests, at most: more than any scope document lists. */
        const val MAX_SCOPE = 1000
        private const val NAME_HASH_BYTES = 8
        private val SYMBOLS = FileKind("accreditation")
    }
}
