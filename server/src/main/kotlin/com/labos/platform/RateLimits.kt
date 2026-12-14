package com.labos.platform

import java.time.Duration

/**
 * How often one thing may happen for one key, such as codes sent from one address (implementation
 * guide §8.7): [tries] at most in any [per], refilled gradually.
 */
data class RateLimit(
    /** Names the limit, such as `consent.code-sent`, and keeps its keys apart from other limits'. */
    val name: String,
    val tries: Long,
    val per: Duration,
) {
    init {
        require(tries > 0) { "Rate limit $name needs at least one try" }
        require(!per.isNegative && !per.isZero) { "Rate limit $name needs a period" }
    }
}

/**
 * Rate limits in the app, behind AWS WAF (guide §8.7). They count in each server task's memory, so
 * they hold back one client, and the database's own limits still apply (ADR-031).
 */
interface RateLimits {
    /** Takes one of [limit]'s tries for [key]; throws [TooManyRequests] when none is left. */
    fun take(
        limit: RateLimit,
        key: String,
    )
}
