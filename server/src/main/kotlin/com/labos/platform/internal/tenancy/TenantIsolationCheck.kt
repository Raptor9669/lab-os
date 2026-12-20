package com.labos.platform.internal.tenancy

import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.stereotype.Component
import java.sql.Connection
import javax.sql.DataSource

/**
 * Stops the server from starting when its database role could read past row-level security
 * (implementation guide §6.1, §6.3, REQ-PLAT-003): a superuser, a role with BYPASSRLS, or the
 * owner of a table with a policy, to none of which the policy applies.
 *
 * Row-level security is enabled, not forced, so that migrations and backfills can run as the
 * owner. That leaves one way to turn tenant isolation off without anyone noticing: deploying the
 * server with the wrong credential. This check closes it.
 */
@Component
internal class TenantIsolationCheck(
    private val dataSource: DataSource,
) : SmartInitializingSingleton {
    override fun afterSingletonsInstantiated() {
        val problems = dataSource.connection.use(::problems)
        check(problems.isEmpty()) {
            "The server's database role can bypass tenant isolation, so the server won't start:\n" + problems.joinToString("\n")
        }
    }

    /** Why [connection]'s role isn't held by row-level security; empty when it is. */
    fun problems(connection: Connection): List<String> =
        buildList {
            connection.prepareStatement(ROLE).use { statement ->
                statement.executeQuery().use { row ->
                    check(row.next()) { "The current database role exists" }
                    val role = row.getString("role")
                    if (row.getBoolean("superuser")) add("$role is a superuser")
                    if (row.getBoolean("bypasses")) add("$role has BYPASSRLS")
                }
            }
            connection.prepareStatement(OWNED).use { statement ->
                statement.executeQuery().use { row ->
                    check(row.next()) { "A count always has a row" }
                    val owned = row.getInt("owned")
                    if (owned > 0) add("it owns $owned tables with row-level security, such as ${row.getString("example")}")
                }
            }
        }

    private companion object {
        const val ROLE = """
            select rolname as role, rolsuper as superuser, rolbypassrls as bypasses
            from pg_roles
            where rolname = current_user
        """

        /** Tables with row-level security that the role owns, itself or through a role it is a member of, and that don't force it. */
        const val OWNED = """
            select count(*) as owned, min(n.nspname || '.' || c.relname) as example
              from pg_class c
              join pg_namespace n on n.oid = c.relnamespace
             where c.relkind in ('r', 'p')
               and c.relrowsecurity
               and not c.relforcerowsecurity
               and pg_has_role(current_user, c.relowner, 'USAGE')
        """
    }
}
