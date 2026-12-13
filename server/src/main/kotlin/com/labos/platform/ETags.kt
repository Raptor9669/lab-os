package com.labos.platform

/**
 * ETags for optimistic locking (implementation guide §7.2). A record's `version` column is its
 * ETag: responses carry it, and updates send it back in If-Match.
 */
object ETags {
    private val STRONG_ETAG = Regex("""^"(\d{1,9})"$""")

    /** The strong ETag for [version], quoted as HTTP requires: `"3"`. */
    fun of(version: Int): String = "\"$version\""

    /**
     * The version an update expects, read from its If-Match header. Anything but a single strong
     * ETag can never match a record, so it is refused like a stale one.
     */
    fun expectedVersion(ifMatch: String): Int =
        STRONG_ETAG.matchEntire(ifMatch.trim())?.groupValues?.get(1)?.toIntOrNull() ?: throw StaleVersion()
}
