package com.labos.orders

/**
 * What a module downstream of orders holds in a visit's patient's name, asked before the visit moves
 * to another patient (ADR-141): orders listens to none of them, so each says for itself. It runs in
 * the move's transaction, holds what it answers about still until that ends, and stops what was under
 * way for the visit, such as a signing.
 */
fun interface VisitMoveCheck {
    /** Throws the problem staff must settle first, when [visit] can't move yet. */
    fun check(visit: VisitSummary)
}
