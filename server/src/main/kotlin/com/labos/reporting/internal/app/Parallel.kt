package com.labos.reporting.internal.app

import com.labos.platform.TenantContext
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore

/**
 * Work on several entries at once, as signing does to meet its targets (plan §6.6, guide §10.4):
 * reports are rendered, and their timestamps requested, a few at a time.
 */
internal object Parallel {
    /**
     * [work] on each of [entries], at most [atOnce] at a time, each for the current tenant; the
     * results in [entries]' order. The first failure fails them all.
     */
    fun <T, R> map(
        entries: List<T>,
        atOnce: Int,
        work: (T) -> R,
    ): List<R> {
        require(atOnce > 0) { "At least one at a time" }
        val tenant = TenantContext.current()
        val permits = Semaphore(atOnce)
        return Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            entries
                .map { entry ->
                    executor.submit<R> {
                        permits.acquire()
                        try {
                            TenantContext.runAs(tenant) { work(entry) }
                        } finally {
                            permits.release()
                        }
                    }
                }.map { future ->
                    try {
                        future.get()
                    } catch (failure: ExecutionException) {
                        throw failure.cause ?: failure
                    }
                }
        }
    }
}
