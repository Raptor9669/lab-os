package com.labos.catalog

import java.util.UUID

/** A package of the lab's tests, ordered together at one price (ADR-052). Never shared across labs. */
@JvmInline
value class PackageId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** A package the lab can order: active, with every test at its active version, in the package's order. */
data class OrderablePackage(
    val id: PackageId,
    val code: String,
    val name: String,
    val tests: List<OrderableTest>,
)

/**
 * The current lab's packages, for the modules that price and order them. It checks no permission:
 * the use case calling it has checked its own.
 */
interface Packages {
    /** Every package the lab can order, by code. */
    fun orderable(): List<OrderablePackage>

    /** Of [ids], those the lab can order, by ID. */
    fun orderable(ids: Collection<PackageId>): Map<PackageId, OrderablePackage>
}
