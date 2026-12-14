package com.labos.saas.internal.app

import com.labos.platform.UsageMeter
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.TestTenants
import com.labos.test.asAdmin
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.support.TransactionTemplate

/** Each lab's monthly usage against its plan (guide §22.4, plan §5.2). */
@IntegrationTest
internal class MonthlyUsageTest
    @Autowired
    constructor(
        private val tenants: TestTenants,
        private val labs: TestLabs,
        private val usage: UsageMeter,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        @Verifies("REQ-ORDR-003")
        fun `a use counts once in the month it is made, only with what it counts, and only for a declared limit`() {
            val lab = tenants.create()
            lab.asAdmin {
                transactions.executeWithoutResult { repeat(2) { usage.record(VISITS) } }
                transactions.executeWithoutResult { status ->
                    usage.record(VISITS)
                    status.setRollbackOnly()
                }
                shouldThrow<IllegalTransactionStateException> { usage.record(VISITS) }
                shouldThrow<IllegalArgumentException> { transactions.executeWithoutResult { usage.record("orders.typo") } }
            }

            labs.visitsThisMonth(lab) shouldBe 2
            labs.visitsThisMonth(tenants.create()) shouldBe 0
        }

        private companion object {
            const val VISITS = "orders.monthly-visits"
        }
    }
