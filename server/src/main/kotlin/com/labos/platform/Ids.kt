package com.labos.platform

import com.fasterxml.uuid.Generators
import java.util.UUID

/**
 * Generates record IDs (implementation guide §6.2, ADR-010).
 *
 * IDs are UUIDv7: time-ordered, so they index well and sort in creation order, and safe to
 * generate anywhere, including on a Lab Connect PC or a phone that is offline. The database never
 * generates them.
 */
object Ids {
    private val generator = Generators.timeBasedEpochGenerator()

    fun new(): UUID = generator.generate()
}

/** A tenant: one lab business, the data fiduciary for its patients. */
@JvmInline
value class TenantId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()

    companion object {
        fun new(): TenantId = TenantId(Ids.new())
    }
}

/** A site of a tenant: a processing lab or a collection centre. */
@JvmInline
value class SiteId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()

    companion object {
        fun new(): SiteId = SiteId(Ids.new())
    }
}

/** A staff member's account in one tenant. */
@JvmInline
value class UserId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()

    companion object {
        fun new(): UserId = UserId(Ids.new())
    }
}

/** An enrolled device: a Lab Connect agent, a signing helper or a shared front-desk PC. */
@JvmInline
value class DeviceId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}
