package com.labos.identity.internal.db

import com.labos.identity.PractitionerId
import com.labos.identity.internal.db.jooq.Tables.PRACTITIONER
import com.labos.identity.internal.db.jooq.Tables.PRACTITIONER_NAME_TOKEN
import com.labos.identity.internal.db.jooq.tables.records.PractitionerRecord
import com.labos.identity.internal.domain.Practitioner
import com.labos.identity.internal.domain.PractitionerDetails
import com.labos.identity.internal.domain.PractitionerName
import com.labos.identity.internal.domain.PractitionerQuery
import com.labos.identity.internal.domain.RegisterKind
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType
import org.springframework.stereotype.Repository

/**
 * The current lab's practitioners (ADR-057). Searches find rows through B-tree indexes, the name
 * tokens and the registration number, as patient search does, and rank by trigram similarity.
 */
@Repository
internal class PractitionerRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        practitioner: Practitioner,
        by: UserId?,
    ) {
        val tenantId = TenantContext.current().value
        dsl
            .insertInto(PRACTITIONER)
            .set(PRACTITIONER.ID, practitioner.id.value)
            .set(PRACTITIONER.TENANT_ID, tenantId)
            .set(PRACTITIONER.FULL_NAME, practitioner.name.asEntered)
            .set(PRACTITIONER.NAME_SCRIPT, practitioner.name.script)
            .set(PRACTITIONER.NAME_LATIN, practitioner.name.latin)
            .set(PRACTITIONER.NAME_KEY, practitioner.name.key)
            .set(PRACTITIONER.QUALIFICATION, practitioner.qualification)
            .set(PRACTITIONER.REGISTER_KIND, practitioner.registerKind.code)
            .set(PRACTITIONER.REGISTER_STATE, practitioner.registerState)
            .set(PRACTITIONER.REGISTRATION_NUMBER, practitioner.registrationNumber)
            .set(PRACTITIONER.HPR_ID, practitioner.hprId)
            .set(PRACTITIONER.MOBILE, practitioner.mobile)
            .set(PRACTITIONER.CREATED_AT, practitioner.createdAt.atUtc())
            .set(PRACTITIONER.CREATED_BY, by?.value)
            .execute()
        insertTokens(practitioner)
    }

    private fun insertTokens(practitioner: Practitioner) {
        val tenantId = TenantContext.current().value
        practitioner.name.tokens
            .fold(dsl.insertInto(PRACTITIONER_NAME_TOKEN, TOKEN_FIELDS)) { insert, token ->
                insert.values(tenantId, token, practitioner.id.value)
            }.onConflictDoNothing()
            .execute()
    }

    /** [id], held until the transaction ends. */
    fun lock(id: PractitionerId): Practitioner? =
        dsl.selectFrom(PRACTITIONER).where(PRACTITIONER.ID.eq(id.value)).forUpdate().fetchOne()?.let(::toPractitioner)

    /** Saves [practitioner]'s name, by which it is then found, qualification and registration. */
    fun correct(practitioner: Practitioner) {
        dsl
            .update(PRACTITIONER)
            .set(PRACTITIONER.FULL_NAME, practitioner.name.asEntered)
            .set(PRACTITIONER.NAME_SCRIPT, practitioner.name.script)
            .set(PRACTITIONER.NAME_LATIN, practitioner.name.latin)
            .set(PRACTITIONER.NAME_KEY, practitioner.name.key)
            .set(PRACTITIONER.QUALIFICATION, practitioner.qualification)
            .set(PRACTITIONER.REGISTER_KIND, practitioner.registerKind.code)
            .set(PRACTITIONER.REGISTER_STATE, practitioner.registerState)
            .set(PRACTITIONER.REGISTRATION_NUMBER, practitioner.registrationNumber)
            .set(PRACTITIONER.HPR_ID, practitioner.hprId)
            .where(PRACTITIONER.ID.eq(practitioner.id.value))
            .execute()
        // The earlier name's words stay, so a doctor is still found by the name old paperwork carries, as a patient is.
        insertTokens(practitioner)
    }

    fun find(id: PractitionerId): Practitioner? =
        dsl.selectFrom(
            PRACTITIONER,
        ).where(PRACTITIONER.ID.eq(id.value)).fetchOne()?.let(::toPractitioner)

    /** Gives [id]'s mobile number as [mobile], or takes it away; whether the lab has [id]. */
    fun setMobile(
        id: PractitionerId,
        mobile: String?,
    ): Boolean = dsl.update(PRACTITIONER).set(PRACTITIONER.MOBILE, mobile).where(PRACTITIONER.ID.eq(id.value)).execute() == 1

    /** Whether the lab has a practitioner, other than [except], with [details]' registration, or its HPR ID. */
    fun isRegistered(
        details: PractitionerDetails,
        except: PractitionerId? = null,
    ): Boolean {
        val sameRegistration =
            PRACTITIONER.REGISTER_KIND
                .eq(details.registerKind.code)
                .and(PRACTITIONER.REGISTER_STATE.eq(details.registerState))
                .and(PRACTITIONER.REGISTRATION_NUMBER.eq(details.registrationNumber))
        val sameHpr = details.hprId?.let(PRACTITIONER.HPR_ID::eq) ?: DSL.falseCondition()
        val another = except?.let { PRACTITIONER.ID.ne(it.value) } ?: DSL.noCondition()
        return dsl.fetchExists(PRACTITIONER, sameRegistration.or(sameHpr), another)
    }

    /** At most [limit] practitioners [query] finds, most alike first. */
    fun search(
        query: PractitionerQuery,
        limit: Int,
    ): List<Practitioner> {
        val (found, score) =
            when (query) {
                is PractitionerQuery.ByRegistration -> {
                    val prefix = query.prefix
                    PRACTITIONER.REGISTRATION_NUMBER.ge(prefix).and(PRACTITIONER.REGISTRATION_NUMBER.lt(prefix + AFTER_LAST)) to
                        DSL.inline(1.0)
                }

                is PractitionerQuery.ByName -> {
                    DSL.and(query.wordPrefixes.map(::hasWordStartingWithAnyOf)) to similarity(query.key)
                }
            }
        return dsl
            .select(PRACTITIONER.fields().toList())
            .select(score)
            .from(PRACTITIONER)
            .where(found)
            .orderBy(score.desc(), PRACTITIONER.FULL_NAME, PRACTITIONER.ID)
            .limit(limit)
            .fetch { toPractitioner(it.into(PRACTITIONER)) }
    }

    private fun hasWordStartingWithAnyOf(prefixes: Set<String>): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(PRACTITIONER_NAME_TOKEN)
                .where(PRACTITIONER_NAME_TOKEN.TENANT_ID.eq(PRACTITIONER.TENANT_ID))
                .and(PRACTITIONER_NAME_TOKEN.PRACTITIONER_ID.eq(PRACTITIONER.ID))
                .and(
                    DSL.or(
                        prefixes.map {
                            PRACTITIONER_NAME_TOKEN.TOKEN.ge(it).and(PRACTITIONER_NAME_TOKEN.TOKEN.lt(it + AFTER_LAST_LETTER))
                        },
                    ),
                ),
        )

    private fun toPractitioner(record: PractitionerRecord): Practitioner =
        Practitioner(
            id = PractitionerId(record.id),
            name = PractitionerName(record.fullName, record.nameScript, record.nameLatin, record.nameKey),
            qualification = record.qualification,
            registerKind = RegisterKind.fromCode(record.registerKind),
            registerState = record.registerState,
            registrationNumber = record.registrationNumber,
            hprId = record.hprId,
            createdAt = record.createdAt.toInstant(),
            mobile = record.mobile,
        )

    private companion object {
        val TOKEN_FIELDS = listOf(PRACTITIONER_NAME_TOKEN.TENANT_ID, PRACTITIONER_NAME_TOKEN.TOKEN, PRACTITIONER_NAME_TOKEN.PRACTITIONER_ID)

        /** Just after the last character a token ([a-z]) or a registration number ([A-Z0-9/.-]) has, in byte order. */
        const val AFTER_LAST_LETTER = "{"
        const val AFTER_LAST = "["

        fun similarity(key: String): Field<Double> =
            DSL.field("extensions.similarity({0}, {1})::double precision", SQLDataType.DOUBLE, PRACTITIONER.NAME_KEY, DSL.`val`(key))
    }
}
