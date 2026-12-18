package com.labos.platform

import com.labos.test.TestDatabase
import com.labos.testkit.Verifies
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import org.junit.jupiter.api.Test
import java.sql.Connection

/**
 * Schema guards that run against the migrated database (implementation guide §6.3, §6.1).
 *
 * - Every table with a tenant_id column has row-level security on and the tenant_isolation policy.
 * - Every view reads as the person asking (security_invoker), so that policy applies through it.
 * - Every table without one is on `db/global-tables.txt`, and every listed table exists.
 * - The application role may delete only from tables on `db/deletable-tables.txt`.
 * - The application role owns nothing, so row-level security always applies to it.
 */
class RlsCoverageTest {
    private val schemas = listOf("framework", "platform") + moduleSchemas()

    @Test
    @Verifies("REQ-PLAT-003")
    fun `every tenant table has row-level security and the tenant isolation policy`() {
        val unprotected =
            TestDatabase.ownerConnection().use { connection ->
                connection.query(
                    """
                    select n.nspname || '.' || c.relname
                      from pg_class c
                      join pg_namespace n on n.oid = c.relnamespace
                     where c.relkind in ('r', 'p')
                       and n.nspname = any (?)
                       and exists (select 1 from pg_attribute a
                                    where a.attrelid = c.oid and a.attname = 'tenant_id' and not a.attisdropped)
                       and (not c.relrowsecurity
                            or not exists (select 1 from pg_policy p
                                            where p.polrelid = c.oid and p.polname = 'tenant_isolation'))
                     order by 1
                    """,
                    schemas,
                )
            }

        withClue("Tenant tables without row-level security: call platform.enable_tenant_isolation in the migration") {
            unprotected.shouldBeEmpty()
        }
    }

    @Test
    @Verifies("REQ-ANLY-003")
    fun `every view reads as the person asking, so row-level security applies to them`() {
        val definerViews =
            TestDatabase.ownerConnection().use { connection ->
                connection.query(
                    """
                    select n.nspname || '.' || c.relname
                      from pg_class c
                      join pg_namespace n on n.oid = c.relnamespace
                     where c.relkind in ('v', 'm')
                       and n.nspname = any (?)
                       and not coalesce('security_invoker=true' = any (c.reloptions), false)
                     order by 1
                    """,
                    schemas,
                )
            }

        withClue("Views without security_invoker, which read as their owner and so bypass row-level security") {
            definerViews.shouldBeEmpty()
        }
    }

    @Test
    @Verifies("REQ-PLAT-003")
    fun `every table without tenant_id is listed as global, and every listed table exists`() {
        val globalTables = listed("db/global-tables.txt")
        val tablesWithoutTenant =
            TestDatabase.ownerConnection().use { connection ->
                connection.query(
                    """
                    select n.nspname || '.' || c.relname
                      from pg_class c
                      join pg_namespace n on n.oid = c.relnamespace
                     where c.relkind in ('r', 'p')
                       and n.nspname = any (?)
                       and c.relname <> 'flyway_schema_history'
                       and not exists (select 1 from pg_attribute a
                                        where a.attrelid = c.oid and a.attname = 'tenant_id' and not a.attisdropped)
                     order by 1
                    """,
                    schemas,
                )
            }

        withClue("Tables without tenant_id that aren't on db/global-tables.txt") {
            (tablesWithoutTenant - globalTables).shouldBeEmpty()
        }
        withClue("Entries on db/global-tables.txt that aren't global tables") {
            (globalTables - tablesWithoutTenant.toSet()).shouldBeEmpty()
        }
    }

    @Test
    @Verifies("REQ-PLAT-009")
    fun `the application may delete only from tables designed for it`() {
        val deletable = listed("db/deletable-tables.txt")
        val withDelete =
            TestDatabase.ownerConnection().use { connection ->
                connection.query(
                    """
                    select table_schema || '.' || table_name
                      from information_schema.role_table_grants
                     where grantee = 'labos_app' and privilege_type in ('DELETE', 'TRUNCATE')
                       and table_schema = any (?)
                     order by 1
                    """,
                    schemas,
                )
            }

        withClue("labos_app holds DELETE on tables not listed in db/deletable-tables.txt") {
            (withDelete.toSet() - deletable).shouldBeEmpty()
        }
    }

    @Test
    @Verifies("REQ-PLAT-001")
    fun `the application role owns nothing and cannot bypass row-level security`() {
        val owned =
            TestDatabase.ownerConnection().use { connection ->
                connection.query(
                    """
                    select n.nspname || '.' || c.relname
                      from pg_class c
                      join pg_namespace n on n.oid = c.relnamespace
                     where pg_get_userbyid(c.relowner) = 'labos_app'
                    union all
                    select 'role attribute: ' || rolname from pg_roles
                     where rolname = 'labos_app' and (rolbypassrls or rolsuper)
                    """,
                )
            }

        owned.shouldBeEmpty()
    }

    private fun moduleSchemas(): List<String> =
        TestDatabase.ownerConnection().use { connection ->
            connection.query("select nspname from pg_namespace where pg_get_userbyid(nspowner) = 'labos_owner'")
        }

    private fun listed(resource: String): Set<String> =
        requireNotNull(javaClass.classLoader.getResource(resource)) { "$resource is missing" }
            .readText()
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toSet()

    private fun Connection.query(
        sql: String,
        schemas: List<String>? = null,
    ): List<String> =
        prepareStatement(sql.trimIndent()).use { statement ->
            if (schemas != null) statement.setArray(1, createArrayOf("text", schemas.distinct().toTypedArray()))
            statement.executeQuery().use { rows ->
                buildList { while (rows.next()) add(rows.getString(1)) }
            }
        }
}
