package com.labos.saas.internal.app

import com.labos.platform.UsageMeter
import com.labos.platform.todayInIst
import com.labos.saas.internal.db.UsageCounterRepository
import com.labos.saas.internal.domain.DeclaredEntitlements
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

/** Counts each lab's monthly usage against its plan's limits (guide §22.4, plan §5.2). */
@Service
internal class MonthlyUsage(
    private val declared: DeclaredEntitlements,
    private val counters: UsageCounterRepository,
    private val clock: Clock,
) : UsageMeter {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun record(limit: String) {
        declared.requireLimit(limit)
        counters.increment(limit, thisMonth())
    }

    private fun thisMonth(): LocalDate = clock.todayInIst().withDayOfMonth(1)
}
