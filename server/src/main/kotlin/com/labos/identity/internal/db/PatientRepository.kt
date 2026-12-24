package com.labos.identity.internal.db

import com.labos.identity.PatientId
import com.labos.identity.Sex
import com.labos.identity.internal.db.jooq.Tables.PATIENT
import com.labos.identity.internal.db.jooq.Tables.PATIENT_CONTACT
import com.labos.identity.internal.db.jooq.Tables.PATIENT_NAME_TOKEN
import com.labos.identity.internal.db.jooq.Tables.PATIENT_NUMBER_SERIES
import com.labos.identity.internal.db.jooq.tables.records.PatientRecord
import com.labos.identity.internal.domain.Abha
import com.labos.identity.internal.domain.AbhaAddress
import com.labos.identity.internal.domain.AbhaNumber
import com.labos.identity.internal.domain.Address
import com.labos.identity.internal.domain.BirthDate
import com.labos.identity.internal.domain.BirthDatePrecision
import com.labos.identity.internal.domain.Contact
import com.labos.identity.internal.domain.ContactRelationship
import com.labos.identity.internal.domain.EmailAddress
import com.labos.identity.internal.domain.LabReference
import com.labos.identity.internal.domain.MatchCandidate
import com.labos.identity.internal.domain.MatchingRules
import com.labos.identity.internal.domain.MobileNumber
import com.labos.identity.internal.domain.Patient
import com.labos.identity.internal.domain.PatientDetails
import com.labos.identity.internal.domain.PatientName
import com.labos.identity.internal.domain.PatientNumber
import com.labos.identity.internal.domain.PatientPage
import com.labos.identity.internal.domain.PatientQuery
import com.labos.identity.internal.domain.PatientSummary
import com.labos.identity.internal.domain.Pincode
import com.labos.identity.internal.domain.SearchCursor
import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Record1
import org.jooq.Select
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The current tenant's patients (implementation guide §22.7). Row-level security limits every
 * query to that tenant.
 *
 * Every query finds rows through B-tree indexes: patient number, mobile number, name tokens, and
 * sex with birth date. pg_trgm only scores the rows found, because under row-level security its
 * operators can't use an index (see the extensions migration).
 */
@Repository
internal class PatientRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        patient: Patient,
        by: UUID?,
    ) = insertAll(listOf(patient), importId = null, by)

    /**
     * Inserts [patients] with their contacts and name tokens, a few hundred to a statement, as
     * added by [importId] when they come from an import.
     */
    fun insertAll(
        patients: List<Patient>,
        importId: UUID?,
        by: UUID?,
    ) {
        val tenantId = TenantContext.current().value
        patients.chunked(ROWS_PER_INSERT).forEach { chunk ->
            chunk
                .fold(dsl.insertInto(PATIENT, PATIENT_FIELDS)) { insert, patient ->
                    insert.values(patientRow(patient, tenantId, importId, by))
                }
                .execute()
            val contacts =
                chunk.flatMap { patient ->
                    patient.details.contacts.mapIndexed { index, contact ->
                        listOf(
                            Ids.new(),
                            tenantId,
                            patient.id.value,
                            (index + 1).toShort(),
                            contact.mobile.digits,
                            contact.relationship.code,
                        )
                    }
                }
            if (contacts.isNotEmpty()) {
                contacts.fold(dsl.insertInto(PATIENT_CONTACT, CONTACT_FIELDS)) { insert, row -> insert.values(row) }.execute()
            }
            chunk
                .flatMap { patient -> patient.details.name.tokens.map { listOf(tenantId, it, patient.id.value) } }
                .fold(dsl.insertInto(PATIENT_NAME_TOKEN, TOKEN_FIELDS)) { insert, row -> insert.values(row) }
                .execute()
        }
    }

    private fun patientRow(
        patient: Patient,
        tenantId: UUID,
        importId: UUID?,
        by: UUID?,
    ): List<Any?> {
        val at = patient.registeredAt.atUtc()
        val details = patient.details
        return listOf(
            patient.id.value,
            tenantId,
            patient.number.value,
            details.name.asEntered,
            details.name.script,
            details.name.latin,
            details.name.key,
            details.sex.code,
            details.birthDate.date,
            details.birthDate.precision.code,
            details.address?.line,
            details.address?.pincode?.value,
            details.labReference?.value,
            details.email?.value,
            details.abha.number?.digits,
            details.abha.address?.value,
            importId,
            RETENTION_CLASS,
            patient.version,
            at,
            by,
            at,
            by,
        )
    }

    fun findById(id: PatientId): Patient? {
        val record = dsl.selectFrom(PATIENT).where(PATIENT.ID.eq(id.value)).fetchOne() ?: return null
        val contacts =
            dsl
                .select(PATIENT_CONTACT.MOBILE, PATIENT_CONTACT.RELATIONSHIP)
                .from(PATIENT_CONTACT)
                .where(PATIENT_CONTACT.PATIENT_ID.eq(id.value), PATIENT_CONTACT.REMOVED_AT.isNull)
                .orderBy(PATIENT_CONTACT.POSITION)
                .fetch { Contact(MobileNumber.of(it.value1()), ContactRelationship.fromCode(it.value2())) }
        return record.toPatient(contacts)
    }

    /** The summary of the patient with [reference], if the lab has one. */
    fun summaryByLabReference(reference: LabReference): PatientSummary? {
        val record =
            dsl
                .select(SUMMARY_FIELDS)
                .from(PATIENT)
                .where(PATIENT.LAB_REFERENCE.eq(reference.value))
                .fetchOne() ?: return null
        return record.toSummary(mobileEndingsOf(listOf(record.get(PATIENT.ID))))
    }

    fun hasLabReference(reference: LabReference): Boolean = dsl.fetchExists(PATIENT, PATIENT.LAB_REFERENCE.eq(reference.value))

    /** Whether a patient whose record isn't merged, other than [except], has [abha]'s number or address. */
    fun hasAbha(
        abha: Abha,
        except: PatientId? = null,
    ): Boolean {
        val same =
            listOfNotNull(
                abha.number?.let { PATIENT.ABHA_NUMBER.eq(it.digits) },
                abha.address?.let { PATIENT.ABHA_ADDRESS.eq(it.value) },
            )
        if (same.isEmpty()) return false
        val others = except?.let { PATIENT.ID.ne(it.value) } ?: DSL.noCondition()
        return dsl.fetchExists(PATIENT, DSL.or(same).and(NOT_MERGED).and(others))
    }

    /** Those of [references] that a patient of the lab has. */
    fun knownLabReferences(references: Collection<LabReference>): Set<LabReference> =
        if (references.isEmpty()) {
            emptySet()
        } else {
            dsl
                .select(PATIENT.LAB_REFERENCE)
                .from(PATIENT)
                .where(PATIENT.LAB_REFERENCE.eq(DSL.any(*references.map { it.value }.toTypedArray())))
                .fetchSet { LabReference.fromStored(it.value1()) }
        }

    /** The patients registered at or after [from] and before [until], either end open, oldest first. */
    fun registeredBetween(
        from: Instant?,
        until: Instant?,
    ): List<PatientId> =
        dsl
            .select(PATIENT.ID)
            .from(PATIENT)
            .where(
                listOfNotNull(
                    from?.let { PATIENT.CREATED_AT.ge(it.atUtc()) },
                    until?.let { PATIENT.CREATED_AT.lt(it.atUtc()) },
                ),
            ).orderBy(PATIENT.CREATED_AT, PATIENT.ID)
            .fetch { PatientId(it.value1()) }

    /** The patients with [numbers], by number; a number no patient has is left out. */
    fun idsByNumber(numbers: Collection<String>): Map<String, PatientId> =
        if (numbers.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(PATIENT.PATIENT_NUMBER, PATIENT.ID)
                .from(PATIENT)
                .where(PATIENT.PATIENT_NUMBER.`in`(numbers))
                .fetchMap({ it.value1() }, { PatientId(it.value2()) })
        }

    /** The patients with [references], each in capitals, by reference; one no patient has is left out. */
    fun idsByLabReference(references: Collection<String>): Map<String, PatientId> =
        if (references.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(PATIENT.LAB_REFERENCE, PATIENT.ID)
                .from(PATIENT)
                .where(PATIENT.LAB_REFERENCE.eq(DSL.any(*references.toTypedArray())))
                .fetchMap({ it.value1() }, { PatientId(it.value2()) })
        }

    /** Each of [ids]' contact numbers, in the order the desk gave them; a patient without any is left out. */
    fun contactsOf(ids: Collection<PatientId>): Map<PatientId, List<Contact>> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(PATIENT_CONTACT.PATIENT_ID, PATIENT_CONTACT.MOBILE, PATIENT_CONTACT.RELATIONSHIP)
                .from(PATIENT_CONTACT)
                .where(PATIENT_CONTACT.PATIENT_ID.`in`(ids.map { it.value }), PATIENT_CONTACT.REMOVED_AT.isNull)
                .orderBy(PATIENT_CONTACT.PATIENT_ID, PATIENT_CONTACT.POSITION)
                .fetchGroups(
                    { PatientId(it.value1()) },
                    { Contact(MobileNumber.of(it.value2()), ContactRelationship.fromCode(it.value3())) },
                )
        }

    /** One page of [query]'s results after [after], best first, then by ID. */
    fun search(
        query: PatientQuery,
        after: SearchCursor?,
        limit: Int,
    ): PatientPage {
        val (found, score) =
            when (query) {
                is PatientQuery.ByNumber -> {
                    PATIENT.PATIENT_NUMBER.eq(query.number.value) to EXACT
                }

                // Only a patient ID leads to a merged record, which shows the one kept (ADR-059).
                is PatientQuery.ByMobile -> {
                    hasMobile(listOf(query.mobile.digits)).and(NOT_MERGED) to EXACT
                }

                is PatientQuery.ByAbhaNumber -> {
                    PATIENT.ABHA_NUMBER.eq(query.number.digits).and(NOT_MERGED) to EXACT
                }

                is PatientQuery.ByAbhaAddress -> {
                    PATIENT.ABHA_ADDRESS.eq(query.address.value).and(NOT_MERGED) to EXACT
                }

                is PatientQuery.ByName -> {
                    DSL.and(query.wordPrefixes.map(::hasWordStartingWithAnyOf)).and(NOT_MERGED) to
                        similarity(query.key)
                }
            }
        val afterCursor = after?.let { score.lt(it.score).or(score.eq(it.score).and(PATIENT.ID.gt(it.id))) } ?: DSL.noCondition()
        val rows =
            dsl
                .select(SUMMARY_FIELDS)
                .select(score)
                .from(PATIENT)
                .where(found)
                .and(afterCursor)
                .orderBy(score.desc(), PATIENT.ID.asc())
                .limit(limit + 1)
                .fetch()
        val page = rows.take(limit)
        val endings = mobileEndingsOf(page.map { it.get(PATIENT.ID) })
        val next = if (rows.size > limit) page.last().let { SearchCursor(it.get(score), it.get(PATIENT.ID)) } else null
        return PatientPage(page.map { it.toSummary(endings) }, next)
    }

    /**
     * The patients who may be the person [details] describes, from the blocks [MatchingRules]
     * describes, most alike in name first.
     */
    fun matchCandidates(
        details: PatientDetails,
        rules: MatchingRules,
    ): List<MatchCandidate> {
        val mobiles = details.mobiles.map { it.digits }
        val nameSimilarity = similarity(details.name.key)
        val sharesMobile: Field<Boolean> = if (mobiles.isEmpty()) DSL.inline(false) else DSL.field(hasMobile(mobiles))
        return dsl
            .select(PATIENT.ID, PATIENT.BIRTH_DATE, PATIENT.BIRTH_DATE_PRECISION, PATIENT.PINCODE, nameSimilarity, sharesMobile)
            .from(PATIENT)
            .where(PATIENT.ID.`in`(candidateIds(details, rules, mobiles)))
            .and(NOT_MERGED)
            .orderBy(nameSimilarity.desc(), PATIENT.ID.asc())
            .limit(rules.maxCandidates)
            .fetch {
                MatchCandidate(
                    patientId = PatientId(it.value1()),
                    nameSimilarity = it.value5(),
                    birthDate = BirthDate(it.value2(), BirthDatePrecision.fromCode(it.value3())),
                    pincode = it.value4()?.let(Pincode::of),
                    sharesMobile = it.value6(),
                )
            }
    }

    /** The records merged into [kept], while they are (ADR-059). */
    fun mergedInto(kept: PatientId): Set<PatientId> =
        dsl
            .select(PATIENT.ID)
            .from(PATIENT)
            .where(PATIENT.MERGED_INTO.eq(kept.value))
            .fetchSet { PatientId(it.value1()) }

    /** Gives [patient]'s record [email], or takes it away. */
    fun setEmail(
        patient: PatientId,
        email: EmailAddress?,
        at: Instant,
        by: UserId?,
    ) {
        dsl
            .update(PATIENT)
            .set(PATIENT.EMAIL, email?.value)
            .set(PATIENT.VERSION, PATIENT.VERSION.plus(1))
            .set(PATIENT.UPDATED_AT, at.atUtc())
            .set(PATIENT.UPDATED_BY, by?.value)
            .where(PATIENT.ID.eq(patient.value))
            .execute()
    }

    /** Makes [patient]'s ABHA exactly [abha]. */
    fun setAbha(
        patient: PatientId,
        abha: Abha,
        at: Instant,
        by: UserId?,
    ) {
        dsl
            .update(PATIENT)
            .set(PATIENT.ABHA_NUMBER, abha.number?.digits)
            .set(PATIENT.ABHA_ADDRESS, abha.address?.value)
            .set(PATIENT.VERSION, PATIENT.VERSION.plus(1))
            .set(PATIENT.UPDATED_AT, at.atUtc())
            .set(PATIENT.UPDATED_BY, by?.value)
            .where(PATIENT.ID.eq(patient.value))
            .execute()
    }

    /** Marks [patient] merged into [kept], or its own again when [kept] is null: a change to its record, by [by] at [at]. */
    fun markMerged(
        patient: PatientId,
        kept: PatientId?,
        at: Instant,
        by: UserId?,
    ) {
        dsl
            .update(PATIENT)
            .set(PATIENT.MERGED_INTO, kept?.value)
            .set(PATIENT.VERSION, PATIENT.VERSION.plus(1))
            .set(PATIENT.UPDATED_AT, at.atUtc())
            .set(PATIENT.UPDATED_BY, by?.value)
            .where(PATIENT.ID.eq(patient.value))
            .execute()
    }

    /** The summaries of [ids], by ID. IDs of no patient of this tenant are left out. */
    fun summaries(ids: Collection<PatientId>): Map<PatientId, PatientSummary> {
        if (ids.isEmpty()) return emptyMap()
        val values = ids.map { it.value }
        val endings = mobileEndingsOf(values)
        return dsl
            .select(SUMMARY_FIELDS)
            .from(PATIENT)
            .where(PATIENT.ID.`in`(values))
            .fetch { it.toSummary(endings) }
            .associateBy { it.id }
    }

    /**
     * The union of the blocks: patients sharing a mobile number, and patients of the same sex born
     * within the tolerance who have the same pincode or a name word in common.
     */
    private fun candidateIds(
        details: PatientDetails,
        rules: MatchingRules,
        mobiles: List<String>,
    ): Select<Record1<UUID>> {
        val blocked = PATIENT.`as`("blocked")
        val years = rules.birthYearWindow(details.birthDate)
        val sameSexAndAge =
            blocked.SEX
                .eq(details.sex.code)
                .and(blocked.BIRTH_DATE.between(LocalDate.of(years.first, 1, 1), LocalDate.of(years.last, DECEMBER, LAST_DAY)))
        val byName: Select<Record1<UUID>> =
            DSL
                .select(PATIENT_NAME_TOKEN.PATIENT_ID)
                .from(PATIENT_NAME_TOKEN)
                .join(blocked)
                .on(blocked.TENANT_ID.eq(PATIENT_NAME_TOKEN.TENANT_ID), blocked.ID.eq(PATIENT_NAME_TOKEN.PATIENT_ID))
                .where(PATIENT_NAME_TOKEN.TOKEN.`in`(details.name.tokens))
                .and(sameSexAndAge)
        val byMobile =
            mobiles.takeIf { it.isNotEmpty() }?.let {
                DSL
                    .select(PATIENT_CONTACT.PATIENT_ID)
                    .from(PATIENT_CONTACT)
                    .where(PATIENT_CONTACT.MOBILE.`in`(it), PATIENT_CONTACT.REMOVED_AT.isNull)
            }
        val byPincode =
            details.address?.pincode?.let {
                DSL.select(blocked.ID).from(blocked).where(blocked.PINCODE.eq(it.value)).and(sameSexAndAge)
            }
        return listOfNotNull(byMobile, byPincode).fold(byName) { union, block -> union.union(block) }
    }

    private fun hasMobile(mobiles: Collection<String>): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(PATIENT_CONTACT)
                .where(PATIENT_CONTACT.TENANT_ID.eq(PATIENT.TENANT_ID))
                .and(PATIENT_CONTACT.PATIENT_ID.eq(PATIENT.ID))
                .and(PATIENT_CONTACT.MOBILE.`in`(mobiles))
                .and(PATIENT_CONTACT.REMOVED_AT.isNull),
        )

    /**
     * A name token starting with one of [prefixes]: one range on the token index for each, since
     * tokens are [a-z]+ compared in byte order.
     */
    private fun hasWordStartingWithAnyOf(prefixes: Set<String>): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(PATIENT_NAME_TOKEN)
                .where(PATIENT_NAME_TOKEN.TENANT_ID.eq(PATIENT.TENANT_ID))
                .and(PATIENT_NAME_TOKEN.PATIENT_ID.eq(PATIENT.ID))
                .and(DSL.or(prefixes.map { PATIENT_NAME_TOKEN.TOKEN.ge(it).and(PATIENT_NAME_TOKEN.TOKEN.lt(it + AFTER_LAST_LETTER)) })),
        )

    /** The last four digits of each patient's contact numbers, in order. */
    private fun mobileEndingsOf(patientIds: Collection<UUID>): Map<UUID, List<String>> {
        if (patientIds.isEmpty()) return emptyMap()
        val ending = DSL.right(PATIENT_CONTACT.MOBILE, MOBILE_ENDING_DIGITS)
        return dsl
            .select(PATIENT_CONTACT.PATIENT_ID, ending)
            .from(PATIENT_CONTACT)
            .where(PATIENT_CONTACT.PATIENT_ID.`in`(patientIds), PATIENT_CONTACT.REMOVED_AT.isNull)
            .orderBy(PATIENT_CONTACT.PATIENT_ID, PATIENT_CONTACT.POSITION)
            .fetchGroups(PATIENT_CONTACT.PATIENT_ID, ending)
    }

    private fun Record.toSummary(endings: Map<UUID, List<String>>): PatientSummary {
        val id = get(PATIENT.ID)
        return PatientSummary(
            id = PatientId(id),
            number = PatientNumber.fromStored(get(PATIENT.PATIENT_NUMBER)),
            fullName = get(PATIENT.FULL_NAME),
            sex = Sex.fromCode(get(PATIENT.SEX)),
            birthDate = BirthDate(get(PATIENT.BIRTH_DATE), BirthDatePrecision.fromCode(get(PATIENT.BIRTH_DATE_PRECISION))),
            mobileEndings = endings[id].orEmpty(),
            pincode = get(PATIENT.PINCODE)?.let(Pincode::of),
            labReference = get(PATIENT.LAB_REFERENCE)?.let(LabReference::fromStored),
            mergedIntoNumber = get(MERGED_INTO_NUMBER)?.let(PatientNumber::fromStored),
        )
    }

    private fun PatientRecord.toPatient(contacts: List<Contact>): Patient =
        Patient(
            id = PatientId(id),
            number = PatientNumber.fromStored(patientNumber),
            details =
                PatientDetails(
                    name = PatientName(fullName, nameScript, nameLatin, nameKey),
                    sex = Sex.fromCode(sex),
                    birthDate = BirthDate(birthDate, BirthDatePrecision.fromCode(birthDatePrecision)),
                    contacts = contacts,
                    address = if (addressLine == null && pincode == null) null else Address(addressLine, pincode?.let(Pincode::of)),
                    labReference = labReference?.let(LabReference::fromStored),
                    email = email?.let(EmailAddress::fromStored),
                    abha = Abha(abhaNumber?.let(AbhaNumber::fromStored), abhaAddress?.let(AbhaAddress::fromStored)),
                ),
            registeredAt = createdAt.toInstant(),
            version = version,
            mergedInto = mergedInto?.let(::PatientId),
        )

    private companion object {
        /** Patients are kept as long as their reports are; the retention engine sets the date (plan §4.7). */
        const val RETENTION_CLASS = "identity.patient"
        const val MOBILE_ENDING_DIGITS = 4
        const val DECEMBER = 12
        const val LAST_DAY = 31

        /** The character after 'z' in byte order, so [prefix, prefix + this) holds every token starting with prefix. */
        const val AFTER_LAST_LETTER = "{"

        /** Number and mobile searches match exactly; every result scores 1 and they come in ID order. */
        val EXACT: Field<Double> = DSL.inline(1.0)

        /** Records merged into another are left out of searches by name or mobile number, and of matches (ADR-059). */
        val NOT_MERGED: Condition = PATIENT.MERGED_INTO.isNull

        private val KEPT = PATIENT.`as`("kept")

        /** The patient ID of the record a patient is merged into. */
        val MERGED_INTO_NUMBER: Field<String> =
            DSL
                .field(DSL.select(KEPT.PATIENT_NUMBER).from(KEPT).where(KEPT.ID.eq(PATIENT.MERGED_INTO)))
                .`as`("merged_into_number")

        val SUMMARY_FIELDS =
            listOf(
                PATIENT.ID,
                PATIENT.PATIENT_NUMBER,
                PATIENT.FULL_NAME,
                PATIENT.SEX,
                PATIENT.BIRTH_DATE,
                PATIENT.BIRTH_DATE_PRECISION,
                PATIENT.PINCODE,
                PATIENT.LAB_REFERENCE,
                MERGED_INTO_NUMBER,
            )

        /** Few enough rows that one statement stays well under PostgreSQL's 65,535 parameters. */
        const val ROWS_PER_INSERT = 500

        /** The columns [patientRow] gives, in its order. */
        val PATIENT_FIELDS =
            listOf(
                PATIENT.ID,
                PATIENT.TENANT_ID,
                PATIENT.PATIENT_NUMBER,
                PATIENT.FULL_NAME,
                PATIENT.NAME_SCRIPT,
                PATIENT.NAME_LATIN,
                PATIENT.NAME_KEY,
                PATIENT.SEX,
                PATIENT.BIRTH_DATE,
                PATIENT.BIRTH_DATE_PRECISION,
                PATIENT.ADDRESS_LINE,
                PATIENT.PINCODE,
                PATIENT.LAB_REFERENCE,
                PATIENT.EMAIL,
                PATIENT.ABHA_NUMBER,
                PATIENT.ABHA_ADDRESS,
                PATIENT.IMPORT_ID,
                PATIENT.RETENTION_CLASS,
                PATIENT.VERSION,
                PATIENT.CREATED_AT,
                PATIENT.CREATED_BY,
                PATIENT.UPDATED_AT,
                PATIENT.UPDATED_BY,
            )

        val CONTACT_FIELDS =
            listOf(
                PATIENT_CONTACT.ID,
                PATIENT_CONTACT.TENANT_ID,
                PATIENT_CONTACT.PATIENT_ID,
                PATIENT_CONTACT.POSITION,
                PATIENT_CONTACT.MOBILE,
                PATIENT_CONTACT.RELATIONSHIP,
            )

        val TOKEN_FIELDS = listOf(PATIENT_NAME_TOKEN.TENANT_ID, PATIENT_NAME_TOKEN.TOKEN, PATIENT_NAME_TOKEN.PATIENT_ID)

        /** pg_trgm similarity of a patient's name key to [key], as a double so that cursors compare exactly. */
        fun similarity(key: String): Field<Double> =
            DSL.field("extensions.similarity({0}, {1})::double precision", SQLDataType.DOUBLE, PATIENT.NAME_KEY, DSL.`val`(key))
    }
}

/**
 * The tenant's patient number counter (guide §6.4). The counter row stays locked until the
 * transaction ends, so registrations and imports queue for it, and one that rolls back leaves no
 * gap.
 */
@Repository
internal class PatientNumberSeries(
    private val dsl: DSLContext,
) {
    /** Allots the tenant's next patient number. */
    fun next(): PatientNumber = next(1).single()

    /** Allots the tenant's next [count] patient numbers, in order. */
    fun next(count: Int): List<PatientNumber> {
        require(count >= 0) { "A count of numbers can't be negative" }
        val first = advance(count.toLong())
        return (first until first + count).map(PatientNumber::of)
    }

    /** Holds the counter until the transaction ends, without allotting a number. */
    fun hold() {
        advance(0)
    }

    /** Moves the counter on by [count] and gives the first number it passed. */
    private fun advance(count: Long): Long {
        val series = PATIENT_NUMBER_SERIES
        return dsl
            .insertInto(series)
            .set(series.TENANT_ID, TenantContext.current().value)
            .set(series.NEXT_VALUE, 1L + count)
            .onConflict(series.TENANT_ID)
            .doUpdate()
            .set(series.NEXT_VALUE, series.NEXT_VALUE.plus(count))
            .returningResult(series.NEXT_VALUE.minus(count))
            .fetchSingle()
            .value1()
    }
}
