package com.labos.results

/**
 * Reopens validated test results so their values can be corrected: before their report is signed
 * (ADR-101), or for a signed report's amendment (ADR-073). It checks no permission: the use case
 * calling it has checked its own.
 */
interface ResultReopening {
    /**
     * Reopens each of [tests] that is validated, for [reason], which the bench is shown: it waits
     * for validation again, its values kept until someone replaces one, with a reason. A test not
     * validated is left as it is. Staff ask, never the system.
     */
    fun reopen(
        tests: Collection<TestResultId>,
        reason: String,
    )
}
