package com.labos.platform.internal.logging

import com.labos.test.IntegrationTest
import com.labos.testkit.Verifies
import com.labos.testkit.synthetic.Canaries
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.sql.Connection
import java.sql.SQLException
import javax.sql.DataSource

/**
 * A row the database refuses is named by its constraint, never repeated: PostgreSQL's DETAIL line
 * would carry the row's values into the exception's message, and from there into a log (guide §8.6).
 */
@IntegrationTest
@Verifies("REQ-SEC-001")
class DatabaseErrorDetailTest
    @Autowired
    constructor(
        private val dataSource: DataSource,
    ) {
        @Test
        fun `a database error names its constraint and doesn't repeat the row's values`() {
            val value = "${Canaries.MOBILE}"

            val refused = shouldThrow<SQLException> { dataSource.connection.use { insertTwice(it, value) } }

            refused.message shouldContain "probe_pkey"
            refused.message shouldNotContain value
        }

        /** Inserts [value] twice into a table with a primary key, in a transaction that is rolled back. */
        private fun insertTwice(
            connection: Connection,
            value: String,
        ) {
            connection.autoCommit = false
            try {
                connection.createStatement().use { it.execute("create temporary table probe (value text primary key) on commit drop") }
                repeat(2) {
                    connection.prepareStatement("insert into probe (value) values (?)").use { insert ->
                        insert.setString(1, value)
                        insert.execute()
                    }
                }
            } finally {
                connection.rollback()
                connection.autoCommit = true
            }
        }
    }
