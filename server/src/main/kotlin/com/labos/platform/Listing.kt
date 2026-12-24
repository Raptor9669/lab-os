package com.labos.platform

/** The first items of a list that is cut at a fixed length, and whether there were more, so the screen can say so. */
data class Listing<T>(
    val items: List<T>,
    val more: Boolean,
) {
    fun <R> map(transform: (List<T>) -> List<R>): Listing<R> = Listing(transform(items), more)

    companion object {
        fun <T> none(): Listing<T> = Listing(emptyList(), more = false)

        /** The first [limit] of what [read] finds, which is asked for one more to know whether there are any. */
        fun <T> first(
            limit: Int,
            read: (Int) -> List<T>,
        ): Listing<T> = read(limit + 1).let { Listing(it.take(limit), it.size > limit) }
    }
}
