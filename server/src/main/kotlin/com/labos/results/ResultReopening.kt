package com.labos.results

/**
 * Reopens validated test results so their values can be corrected, for a signed report's amendment
 * (ADR-073), whose record keeps the reason. It checks no permission: the use case calling it has
 * checked its own.
 */
interface ResultReopening {
    /**
     * Reopens each of [tests] that is validated: it waits for validation again, its values kept until
     * someone replaces one, with a reason. A test not validated is left as it is.
     */
    fun reopen(tests: Collection<TestResultId>)
}
