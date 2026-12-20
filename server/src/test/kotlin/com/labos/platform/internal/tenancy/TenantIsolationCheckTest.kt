package com.labos.platform.internal.tenancy

import com.labos.test.TestDatabase
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.jdbc.datasource.DriverManagerDataSource

/** The start-up check of the server's database role, against the migrated database (guide §6.1, §6.3). */
class TenantIsolationCheckTest {
    @Test
    @Verifies("REQ-PLAT-003")
    fun `the application role is held by row-level security`() {
        val check = TenantIsolationCheck(dataSource(TestDatabase.APP_USER))

        TestDatabase.appConnection().use { check.problems(it) }.shouldBeEmpty()
        check.afterSingletonsInstantiated()
    }

    @Test
    @Verifies("REQ-PLAT-003")
    fun `the server won't start as the owner, whom no policy holds`() {
        val check = TenantIsolationCheck(dataSource(TestDatabase.OWNER_USER))

        val refused = shouldThrow<IllegalStateException> { check.afterSingletonsInstantiated() }

        refused.message shouldContain "can bypass tenant isolation"
        refused.message shouldContain "tables with row-level security"
    }

    private fun dataSource(user: String) = DriverManagerDataSource(TestDatabase.jdbcUrl, user, user)
}
