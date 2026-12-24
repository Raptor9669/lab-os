package com.labos.identity.internal.db

import com.labos.identity.internal.db.jooq.Tables.PATIENT
import com.labos.identity.internal.db.jooq.Tables.PATIENT_CONTACT
import com.labos.identity.internal.db.jooq.Tables.PATIENT_CONTACT_CHANGE
import com.labos.identity.internal.domain.Contact
import com.labos.identity.internal.domain.ContactChange
import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** Changes to the numbers on a patient's record (ADR-140): the record as changed, and what it said before. */
@Repository
internal class PatientContactRepository(
    private val dsl: DSLContext,
) {
    /** Makes the numbers of the record [change] is of exactly [contacts], in order, and keeps what they were. */
    fun apply(
        change: ContactChange,
        contacts: List<Contact>,
    ) {
        val tenantId = TenantContext.current().value
        val patient = change.patientId.value
        dsl
            .insertInto(PATIENT_CONTACT_CHANGE)
            .set(PATIENT_CONTACT_CHANGE.ID, change.id)
            .set(PATIENT_CONTACT_CHANGE.TENANT_ID, tenantId)
            .set(PATIENT_CONTACT_CHANGE.PATIENT_ID, patient)
            .set(PATIENT_CONTACT_CHANGE.PREVIOUS_MOBILES, change.previous.map { it.mobile.digits }.toTypedArray())
            .set(PATIENT_CONTACT_CHANGE.PREVIOUS_RELATIONSHIPS, change.previous.map { it.relationship.code }.toTypedArray())
            .set(PATIENT_CONTACT_CHANGE.REASON, change.reason)
            .set(PATIENT_CONTACT_CHANGE.CHANGED_AT, change.changedAt.atUtc())
            .set(PATIENT_CONTACT_CHANGE.CHANGED_BY, change.changedBy.value)
            .execute()
        dsl
            .update(PATIENT_CONTACT)
            .set(PATIENT_CONTACT.REMOVED_AT, change.changedAt.atUtc())
            .where(PATIENT_CONTACT.PATIENT_ID.eq(patient), PATIENT_CONTACT.REMOVED_AT.isNull)
            .execute()
        contacts.forEachIndexed { index, contact ->
            dsl
                .insertInto(PATIENT_CONTACT)
                .set(PATIENT_CONTACT.ID, Ids.new())
                .set(PATIENT_CONTACT.TENANT_ID, tenantId)
                .set(PATIENT_CONTACT.PATIENT_ID, patient)
                .set(PATIENT_CONTACT.POSITION, (index + 1).toShort())
                .set(PATIENT_CONTACT.MOBILE, contact.mobile.digits)
                .set(PATIENT_CONTACT.RELATIONSHIP, contact.relationship.code)
                .execute()
        }
        dsl
            .update(PATIENT)
            .set(PATIENT.VERSION, PATIENT.VERSION.plus(1))
            .set(PATIENT.UPDATED_AT, change.changedAt.atUtc())
            .set(PATIENT.UPDATED_BY, change.changedBy.value)
            .where(PATIENT.ID.eq(patient))
            .execute()
    }
}
