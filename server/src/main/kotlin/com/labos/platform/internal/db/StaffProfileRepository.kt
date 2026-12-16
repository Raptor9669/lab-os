package com.labos.platform.internal.db

import com.labos.platform.CouncilRegistration
import com.labos.platform.Degree
import com.labos.platform.Qualification
import com.labos.platform.StaffProfile
import com.labos.platform.Subject
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.internal.db.jooq.Tables.STAFF_PROFILE
import com.labos.platform.internal.db.jooq.tables.records.StaffProfileRecord
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
import java.time.OffsetDateTime
import java.util.UUID

/** The staff registry of the current tenant (ADR-047): a profile for each staff member the lab has recorded one for. */
@Repository
internal class StaffProfileRepository(
    private val dsl: DSLContext,
) {
    fun find(user: UserId): StaffProfile? =
        dsl
            .selectFrom(STAFF_PROFILE)
            .where(STAFF_PROFILE.USER_ID.eq(user.value))
            .fetchOne()
            ?.toProfile()

    /** The profile of each of [users] that has one. */
    fun findAll(users: Collection<UserId>): Map<UserId, StaffProfile> =
        dsl
            .selectFrom(STAFF_PROFILE)
            .where(STAFF_PROFILE.USER_ID.`in`(users.map { it.value }))
            .fetch { it.toProfile() }
            .associateBy { it.userId }

    /** Records [profile], in place of any the staff member had. */
    fun save(
        profile: StaffProfile,
        at: OffsetDateTime,
        by: UUID?,
    ) {
        val registration = profile.councilRegistration
        dsl
            .insertInto(STAFF_PROFILE)
            .set(STAFF_PROFILE.TENANT_ID, TenantContext.current().value)
            .set(STAFF_PROFILE.USER_ID, profile.userId.value)
            .set(STAFF_PROFILE.REGISTERED_NAME, profile.registeredName)
            .set(STAFF_PROFILE.QUALIFICATIONS, JSONB.valueOf(QualificationJson.write(profile.qualifications)))
            .set(STAFF_PROFILE.COUNCIL, registration?.council)
            .set(STAFF_PROFILE.COUNCIL_NUMBER, registration?.number)
            .set(STAFF_PROFILE.COUNCIL_VALID_UNTIL, registration?.validUntil)
            .set(STAFF_PROFILE.CREATED_AT, at)
            .set(STAFF_PROFILE.CREATED_BY, by)
            .set(STAFF_PROFILE.UPDATED_AT, at)
            .set(STAFF_PROFILE.UPDATED_BY, by)
            .onConflict(STAFF_PROFILE.TENANT_ID, STAFF_PROFILE.USER_ID)
            .doUpdate()
            .set(STAFF_PROFILE.REGISTERED_NAME, profile.registeredName)
            .set(STAFF_PROFILE.QUALIFICATIONS, JSONB.valueOf(QualificationJson.write(profile.qualifications)))
            .set(STAFF_PROFILE.COUNCIL, registration?.council)
            .set(STAFF_PROFILE.COUNCIL_NUMBER, registration?.number)
            .set(STAFF_PROFILE.COUNCIL_VALID_UNTIL, registration?.validUntil)
            .set(STAFF_PROFILE.UPDATED_AT, at)
            .set(STAFF_PROFILE.UPDATED_BY, by)
            .execute()
    }

    private fun StaffProfileRecord.toProfile(): StaffProfile =
        StaffProfile(
            userId = UserId(userId),
            registeredName = registeredName,
            qualifications = QualificationJson.read(qualifications.data()),
            councilRegistration = council?.let { CouncilRegistration(it, checkNotNull(councilNumber), councilValidUntil) },
        )

    /** Qualifications as the table stores them: `[{"degree": "md", "subject": "pathology"}]`, in the order recorded. */
    private object QualificationJson {
        private val mapper =
            JsonMapper
                .builder()
                .addModule(KotlinModule.Builder().build())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build()

        fun write(qualifications: Set<Qualification>): String =
            mapper.writeValueAsString(qualifications.map { Stored(it.degree.code, it.subject.code) })

        fun read(json: String): Set<Qualification> =
            mapper.readValue<List<Stored>>(json).mapTo(LinkedHashSet()) {
                Qualification(checkNotNull(Degree.fromCode(it.degree)), checkNotNull(Subject.fromCode(it.subject)))
            }

        private data class Stored(
            val degree: String,
            val subject: String,
        )
    }
}
