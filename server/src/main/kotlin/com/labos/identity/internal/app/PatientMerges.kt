package com.labos.identity.internal.app

import com.labos.identity.PatientId
import com.labos.identity.events.PatientsMerged
import com.labos.identity.events.PatientsUnmerged
import com.labos.identity.internal.IdentityFeatures
import com.labos.identity.internal.IdentityPermissions
import com.labos.identity.internal.db.PatientMergeRepository
import com.labos.identity.internal.db.PatientRepository
import com.labos.identity.internal.domain.InvalidMerge
import com.labos.identity.internal.domain.MergeDetailsDiffer
import com.labos.identity.internal.domain.MergeForm
import com.labos.identity.internal.domain.MergeGuard
import com.labos.identity.internal.domain.MergeTerms
import com.labos.identity.internal.domain.MergeUndoing
import com.labos.identity.internal.domain.MergeUndone
import com.labos.identity.internal.domain.Patient
import com.labos.identity.internal.domain.PatientMerge
import com.labos.identity.internal.domain.PatientMergeId
import com.labos.identity.internal.domain.PatientSummary
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaffNames
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A merge with what its screens show: each record's patient ID and name, and who merged and undid it. */
internal data class MergeDetails(
    val merge: PatientMerge,
    val kept: PatientSummary,
    val merged: PatientSummary,
    val mergedByName: String?,
    val undoneByName: String?,
)

/**
 * Merges a duplicate patient record into the one kept, and undoes it (REQ-IDEN-012, ADR-059).
 * Nothing is deleted or rewritten: the duplicate is marked merged, and other modules read a
 * person's records together through `Patients.records`.
 */
@Service
internal class PatientMerges(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val patients: PatientRepository,
    private val merges: PatientMergeRepository,
    private val names: StaffNames,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun merge(form: MergeForm): MergeDetails {
        entitlements.require(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.MERGE, Purpose.CARE)
        merges.lock(listOf(form.kept, form.merged))
        val reason = checked(form)
        val now = clock.nowMicros()
        val by = ActorContext.current().userId
        val merge = PatientMerge(PatientMergeId(Ids.new()), form.kept, form.merged, reason, now, by)
        merges.insert(merge)
        patients.markMerged(form.merged, form.kept, now, by)
        audit("identity.patient.merged", merge)
        events.publishEvent(PatientsMerged(Ids.new(), TenantContext.current(), now, merge.id.value, merge.kept, merge.merged))
        return details(listOf(merge)).single()
    }

    @Transactional
    fun undo(
        id: PatientMergeId,
        entered: String?,
    ): MergeDetails {
        entitlements.require(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.MERGE, Purpose.CARE)
        val found = merges.find(id) ?: throw ResourceNotFound("patient-merge")
        merges.lock(listOf(found.kept, found.merged))
        val errors = mutableListOf<FieldError>()
        val reason = MergeTerms.reason(entered, errors) ?: throw InvalidMerge(errors)
        // Read again under the lock: another undoing may have come first.
        val merge = checkNotNull(merges.find(id))
        if (!merge.current) throw MergeUndone()
        val now = clock.nowMicros()
        val by = ActorContext.current().userId
        val undoing = MergeUndoing(reason, now, by)
        merges.undo(merge.id, undoing)
        patients.markMerged(merge.merged, null, now, by)
        val undone = merge.copy(undoing = undoing)
        audit("identity.patient.unmerged", undone)
        events.publishEvent(PatientsUnmerged(Ids.new(), TenantContext.current(), now, merge.id.value, merge.kept, merge.merged))
        return details(listOf(undone)).single()
    }

    /** The merges into [kept]: the current ones first, then those undone. */
    @Transactional(readOnly = true)
    fun into(kept: PatientId): List<MergeDetails> {
        policy.require(IdentityPermissions.VIEW, Purpose.CARE)
        if (patients.findById(kept) == null) throw ResourceNotFound("patient")
        return details(merges.into(kept))
    }

    /** The merge [merged] is under, while it is. */
    @Transactional(readOnly = true)
    fun currentOf(merged: Patient): MergeDetails? {
        policy.require(IdentityPermissions.VIEW, Purpose.CARE)
        if (merged.mergedInto == null) return null
        return merges.currentOf(merged.id)?.let { details(listOf(it)).single() }
    }

    /** [form]'s reason, or every reason the two records can't be merged. */
    private fun checked(form: MergeForm): String {
        val errors = mutableListOf<FieldError>()
        val reason = MergeTerms.reason(form.reason, errors)
        val kept = patients.findById(form.kept)
        val merged = patients.findById(form.merged)
        if (form.kept == form.merged) {
            errors += FieldError(MERGED, "Same")
        } else {
            when {
                kept == null -> errors += FieldError(KEPT, "Unknown")
                kept.mergedInto != null -> errors += FieldError(KEPT, "Merged")
            }
            when {
                merged == null -> errors += FieldError(MERGED, "Unknown")
                merged.mergedInto != null -> errors += FieldError(MERGED, "Merged")
                patients.mergedInto(merged.id).isNotEmpty() -> errors += FieldError(MERGED, "HasMerges")
            }
        }
        if (errors.isNotEmpty() || reason == null) throw InvalidMerge(errors)
        // Records that disagree on who the patient is aren't taken for one person's until one is corrected (ADR-103).
        if (!MergeGuard.sameSexAndBirth(checkNotNull(kept).details, checkNotNull(merged).details)) throw MergeDetailsDiffer()
        return reason
    }

    private fun details(list: List<PatientMerge>): List<MergeDetails> {
        val summaries = patients.summaries(list.flatMap { listOf(it.kept, it.merged) }.distinct())
        val staff = names.of(list.flatMap { listOfNotNull(it.mergedBy, it.undoing?.by) }.toSet())
        return list.map { merge ->
            MergeDetails(
                merge = merge,
                kept = summaries.getValue(merge.kept),
                merged = summaries.getValue(merge.merged),
                mergedByName = merge.mergedBy?.let(staff::get),
                undoneByName = merge.undoing?.by?.let(staff::get),
            )
        }
    }

    private fun audit(
        action: String,
        merge: PatientMerge,
    ) {
        auditLog.record(
            AuditEntry(
                action,
                "identity.patient-merge",
                merge.id.value,
                Purpose.CARE,
                detail = mapOf("keptPatientId" to merge.kept.value, "mergedPatientId" to merge.merged.value),
            ),
        )
    }

    private companion object {
        const val KEPT = "keptPatientId"
        const val MERGED = "mergedPatientId"
    }
}
