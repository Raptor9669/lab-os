package com.labos.platform

/**
 * Counts what the current lab uses each month against its plan, such as patient visits (guide
 * §22.4). `saas` implements it. A count only records: going over a monthly limit is billed, never
 * refused (plan §5.2).
 */
interface UsageMeter {
    /**
     * Counts one use of [limit], a declared limit, by the current lab in the current month in IST,
     * in the caller's transaction, so a use that rolls back is not counted.
     */
    fun record(limit: String)
}
