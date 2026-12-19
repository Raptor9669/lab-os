package com.labos.platform.internal.export

import com.labos.platform.ExportArchive
import com.labos.platform.TenantExportPart
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component

/**
 * Writes the tenant tables of a module's schema as CSV, as the module's [TenantExportPart] declares
 * them (ADR-091): every base table with a `tenant_id`, all its columns but those excluded, read under
 * row-level security, so only the current tenant's rows come out. Rows stream from a cursor.
 */
@Component
internal class TenantTableDump(
    private val dsl: DSLContext,
) {
    /** Writes [part]'s tables into [archive] under `csv/<schema>/`. */
    fun write(
        part: TenantExportPart,
        archive: ExportArchive,
    ) {
        val columns = columnsOf(part.schema)
        val unknown =
            (part.excludedTables - columns.keys) +
                part.excludedColumns.filterNot { it.substringAfter('.') in columns[it.substringBefore('.')].orEmpty() }
        check(unknown.isEmpty()) { "The ${part.module} export excludes what its schema doesn't have: $unknown" }
        columns
            .filterKeys { it !in part.excludedTables }
            .forEach { (table, all) ->
                val exported = all.filterNot { "$table.$it" in part.excludedColumns }
                write(part.schema, table, exported, archive)
            }
    }

    private fun write(
        schema: String,
        table: String,
        columns: List<String>,
        archive: ExportArchive,
    ) {
        val ordering = if ("id" in columns) listOf(DSL.field(DSL.name("id"))) else columns.map { DSL.field(DSL.name(it)) }
        dsl
            .select(columns.map { DSL.field(DSL.name(it)) })
            .from(DSL.table(DSL.name(schema, table)))
            .orderBy(ordering)
            .fetchSize(FETCH_SIZE)
            .fetchLazy()
            .use { cursor ->
                archive.csv(
                    "csv/$schema/$table.csv",
                    columns,
                    cursor.iterator().asSequence().map { record -> columns.indices.map { record.get(it) } },
                )
            }
    }

    /** Each tenant table of [schema] and its columns, in table name and column order. */
    private fun columnsOf(schema: String): Map<String, List<String>> =
        dsl
            .resultQuery(
                """
                select c.table_name, c.column_name
                from information_schema.columns c
                join information_schema.tables t on t.table_schema = c.table_schema and t.table_name = c.table_name
                where c.table_schema = {0} and t.table_type = 'BASE TABLE'
                  and exists (
                    select 1 from information_schema.columns k
                    where k.table_schema = c.table_schema and k.table_name = c.table_name and k.column_name = 'tenant_id'
                  )
                order by c.table_name, c.ordinal_position
                """.trimIndent(),
                DSL.inline(schema),
            ).fetch()
            .groupBy({ it.get(0, String::class.java) }, { it.get(1, String::class.java) })
            .toSortedMap()

    private companion object {
        const val FETCH_SIZE = 1_000
    }
}
