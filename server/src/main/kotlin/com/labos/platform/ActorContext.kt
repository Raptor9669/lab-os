package com.labos.platform

import java.util.UUID

/** Who performs an action (implementation guide §6.6). */
enum class ActorType(
    val code: String,
) {
    /** A lab's staff member, signed in. */
    USER("user"),

    /** One of our team, inside a support session the lab approved (guide §8.5). */
    SUPPORT("support"),

    /** Lab OS itself: a job or an event listener. */
    SYSTEM("system"),

    /** An enrolled device, such as a Lab Connect agent. */
    DEVICE("device"),

    /**
     * A patient, or whoever holds the link for them, acting on their own record through a link the
     * lab gave them (ADR-031). The actor's ID is the patient's.
     */
    PATIENT("patient"),

    /**
     * One of our own team, signed in to the ops console (ADR-035). The actor's ID is their account
     * in the ops realm. Operators set labs up and change their plans; they never see a lab's data.
     */
    OPERATOR("operator"),
}

/**
 * The actor behind the current code, with where they are working. Every audit event and every
 * clinical step records it (plan §3.2).
 */
data class Actor(
    val type: ActorType,
    val id: UUID?,
    val siteId: SiteId? = null,
    val deviceId: DeviceId? = null,
    /** For a support actor, the session that lets them in (ADR-089); null for every other actor. */
    val support: SupportGrant? = null,
) {
    init {
        require(type == ActorType.SYSTEM || id != null) { "A ${type.code} actor needs an ID" }
        require((type == ActorType.SUPPORT) == (support != null)) { "A support actor, and only one, acts within a support session" }
    }

    /** The staff member's user ID, when the actor is a signed-in user. */
    val userId: UserId? get() = if (type == ActorType.USER && id != null) UserId(id) else null

    /** The patient's ID, when the actor is a patient acting through a link. */
    val patientId: UUID? get() = if (type == ActorType.PATIENT) id else null

    /** The operator's ID, when the actor is one of our team in the ops console. */
    val operatorId: UUID? get() = if (type == ActorType.OPERATOR) id else null

    companion object {
        val SYSTEM = Actor(ActorType.SYSTEM, null)

        fun user(
            userId: UserId,
            siteId: SiteId? = null,
            deviceId: DeviceId? = null,
        ): Actor = Actor(ActorType.USER, userId.value, siteId, deviceId)

        fun patient(patientId: UUID): Actor = Actor(ActorType.PATIENT, patientId)

        fun operator(operatorId: UUID): Actor = Actor(ActorType.OPERATOR, operatorId)

        /** One of our team inside the lab, by the support session [grant] (ADR-089). The actor's ID is the operator's. */
        fun support(grant: SupportGrant): Actor = Actor(ActorType.SUPPORT, grant.operatorId, support = grant)

        /** An enrolled device acting for itself, such as a Lab Connect agent on its channel (ADR-042). */
        fun device(
            deviceId: DeviceId,
            siteId: SiteId? = null,
        ): Actor = Actor(ActorType.DEVICE, deviceId.value, siteId, deviceId)
    }
}

/** The actor the current code runs as. Set alongside [TenantContext], for the same scope. */
object ActorContext {
    private val current: ScopedValue<Actor> = ScopedValue.newInstance()

    /** The current actor. Throws when none is set: every action must have an actor. */
    fun current(): Actor = currentOrNull() ?: error("No actor is set for this code. Use ActorContext.runAs.")

    fun currentOrNull(): Actor? = if (current.isBound) current.get() else null

    fun <T> runAs(
        actor: Actor,
        block: () -> T,
    ): T = ScopedValue.where(current, actor).call(ScopedValue.CallableOp<T, RuntimeException> { block() })
}
