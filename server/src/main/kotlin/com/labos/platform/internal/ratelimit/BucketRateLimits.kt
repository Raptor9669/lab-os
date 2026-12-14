package com.labos.platform.internal.ratelimit

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.labos.platform.RateLimit
import com.labos.platform.RateLimits
import com.labos.platform.TooManyRequests
import io.github.bucket4j.Bandwidth
import io.github.bucket4j.Bucket
import io.github.bucket4j.TimeMeter
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Rate limits as Bucket4j token buckets in this server task's memory (implementation guide §8.7).
 * Each limit keeps its buckets in a cache of its own, which forgets a key once it has been idle for
 * the limit's period: by then its bucket would be full again anyway. The cache is bounded, so a
 * flood of new keys can't exhaust memory; the oldest keys go first.
 */
@Component
internal class BucketRateLimits(
    clock: Clock,
) : RateLimits {
    private val time = ClockTimeMeter(clock)
    private val limits = ConcurrentHashMap<String, LimitBuckets>()

    override fun take(
        limit: RateLimit,
        key: String,
    ) {
        val buckets = limits.computeIfAbsent(limit.name) { LimitBuckets(limit, time) }
        check(buckets.limit == limit) { "Rate limit ${limit.name} is defined twice, differently" }
        if (!buckets.bucketFor(key).tryConsume(1)) {
            log.info("Rate limit {} refused a request", limit.name)
            throw TooManyRequests()
        }
    }

    private class LimitBuckets(
        val limit: RateLimit,
        private val time: TimeMeter,
    ) {
        private val bandwidth: Bandwidth = Bandwidth.builder().capacity(limit.tries).refillGreedy(limit.tries, limit.per).build()
        private val buckets: Cache<String, Bucket> =
            Caffeine
                .newBuilder()
                .maximumSize(MAX_KEYS)
                .expireAfterAccess(limit.per)
                .build()

        fun bucketFor(key: String): Bucket = buckets.get(key) { Bucket.builder().addLimit(bandwidth).withCustomTimePrecision(time).build() }
    }

    /** Bucket4j's clock: the application's, so tests can move time on (guide §5.3). */
    private class ClockTimeMeter(
        private val clock: Clock,
    ) : TimeMeter {
        override fun currentTimeNanos(): Long {
            val now = clock.instant()
            return TimeUnit.SECONDS.toNanos(now.epochSecond) + now.nano
        }

        override fun isWallClockBased(): Boolean = true
    }

    private companion object {
        const val MAX_KEYS = 100_000L
        val log = LoggerFactory.getLogger(BucketRateLimits::class.java)
    }
}
