package com.labos.catalog.internal.db

import com.labos.catalog.internal.db.jooq.Tables.BASE_TEST
import com.labos.catalog.internal.db.jooq.tables.records.BaseTestRecord
import com.labos.catalog.internal.domain.BaseTest
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** The India base catalogue imported into this cell's database (a global table, guide §6.3). */
@Repository
internal class BaseTestRepository(
    private val dsl: DSLContext,
) {
    /** The content hash of every imported base test, by code. */
    fun importedHashes(): Map<String, String> =
        dsl
            .select(BASE_TEST.CODE, BASE_TEST.CONTENT_HASH)
            .from(BASE_TEST)
            .fetch { (code, hash) -> code to hash }
            .toMap()

    /** Imports [test], unless another server instance just did. */
    fun insertIfAbsent(
        test: BaseTest,
        at: OffsetDateTime,
    ) {
        dsl
            .insertInto(BASE_TEST)
            .set(BASE_TEST.CODE, test.code)
            .set(BASE_TEST.RELEASE, test.release)
            .set(BASE_TEST.NAME, test.name)
            .set(BASE_TEST.LOINC_CODE, test.loinc)
            .set(BASE_TEST.UCUM_UNIT, test.unit)
            .set(BASE_TEST.SPECIMEN_CODE, test.specimenCode)
            .set(BASE_TEST.SPECIMEN_NAME, test.specimenName)
            .set(BASE_TEST.METHODS, test.methods.toTypedArray())
            .set(BASE_TEST.SYNONYMS, test.synonyms.toTypedArray())
            .set(BASE_TEST.SOURCE, test.source)
            .set(BASE_TEST.APPROVED_BY, test.approvedBy)
            .set(BASE_TEST.APPROVED_ON, test.approvedOn)
            .set(BASE_TEST.CONTENT_HASH, test.contentHash())
            .set(BASE_TEST.IMPORTED_AT, at)
            .onConflictDoNothing()
            .execute()
    }

    fun all(): List<BaseTest> = dsl.selectFrom(BASE_TEST).fetch(::toBaseTest)

    fun findByCodes(codes: Collection<String>): Map<String, BaseTest> =
        if (codes.isEmpty()) {
            emptyMap()
        } else {
            dsl.selectFrom(BASE_TEST).where(BASE_TEST.CODE.`in`(codes)).fetch(::toBaseTest).associateBy { it.code }
        }

    fun exists(code: String): Boolean = dsl.fetchExists(BASE_TEST, BASE_TEST.CODE.eq(code))

    /**
     * Base tests whose code or LOINC code is [query], or whose name or a synonym contains each of
     * its words, by name; none for a query of only spaces. The catalogue is small, so a scan is fine.
     */
    fun search(
        query: String,
        limit: Int,
    ): List<BaseTest> {
        val words = query.trim().split(WHITESPACE).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val byCode = BASE_TEST.CODE.equalIgnoreCase(query.trim()).or(BASE_TEST.LOINC_CODE.eq(query.trim()))
        val byWords = DSL.and(words.map(::nameOrSynonymContains))
        return dsl
            .selectFrom(BASE_TEST)
            .where(byCode.or(byWords))
            .orderBy(BASE_TEST.NAME, BASE_TEST.CODE)
            .limit(limit)
            .fetch(::toBaseTest)
    }

    /** jOOQ escapes the word's `%` and `_`, so they match only themselves. */
    private fun nameOrSynonymContains(word: String): Condition {
        val synonym = DSL.field(DSL.name("synonym"), String::class.java)
        val synonyms = DSL.selectOne().from(DSL.unnest(BASE_TEST.SYNONYMS).`as`("s", "synonym")).where(synonym.containsIgnoreCase(word))
        return BASE_TEST.NAME.containsIgnoreCase(word).or(DSL.exists(synonyms))
    }

    private fun toBaseTest(record: BaseTestRecord): BaseTest =
        BaseTest(
            code = record.code,
            release = record.release,
            name = record.name,
            loinc = record.loincCode,
            unit = record.ucumUnit,
            specimenCode = record.specimenCode,
            specimenName = record.specimenName,
            methods = record.methods.filterNotNull(),
            synonyms = record.synonyms.filterNotNull(),
            source = record.source,
            approvedBy = record.approvedBy,
            approvedOn = record.approvedOn,
        )

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}
