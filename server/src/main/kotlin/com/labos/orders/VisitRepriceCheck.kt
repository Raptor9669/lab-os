package com.labos.orders

/**
 * What a module downstream of orders has charged at a visit's prices, asked before its rate card is
 * corrected (ADR-153): orders listens to none of them, so each says for itself. It runs in the
 * correction's transaction and holds what it answers about still until that ends.
 */
fun interface VisitRepriceCheck {
    /** Throws the problem staff must settle first, when [visit] can't be priced again yet. */
    fun check(visit: VisitSummary)
}
