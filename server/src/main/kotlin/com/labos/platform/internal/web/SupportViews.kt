package com.labos.platform.internal.web

import com.labos.platform.ActorContext
import com.labos.platform.ActorType
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Purpose
import com.labos.platform.Requires
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.HandlerMapping
import java.util.UUID

/** Records in the lab's audit trail each thing our team asks to see in a support session (ADR-138). */
@Service
internal class SupportViews(
    private val auditLog: AuditLog,
) {
    /**
     * Records that [operation], which [permission] opens for [purpose], was asked for, about the records
     * [ids] names: IDs only, never what was searched for, which can be a patient's name or mobile number.
     */
    @Transactional
    fun record(
        operation: String,
        permission: String,
        purpose: Purpose,
        ids: Map<String, UUID>,
    ) {
        auditLog.record(
            AuditEntry(
                action = "platform.support.viewed",
                // The kind of record the permission is about: `identity.patient` of `identity.patient.view`.
                entityType = permission.substringBeforeLast('.'),
                entityId = ids.values.singleOrNull(),
                purpose = purpose,
                detail = ids + ("operation" to operation),
            ),
        )
    }
}

/**
 * Has [SupportViews] record each request of a support session before it is answered: one that can't be
 * recorded isn't shown. It runs once [PermissionInterceptor] has let the request through.
 */
internal class SupportViewInterceptor(
    private val views: SupportViews,
) : HandlerInterceptor {
    override fun preHandle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any,
    ): Boolean {
        if (handler !is HandlerMethod || ActorContext.currentOrNull()?.type != ActorType.SUPPORT) return true
        val requires = handler.getMethodAnnotation(Requires::class.java) ?: return true
        views.record(handler.method.name, requires.permission, requires.purpose, ids(request))
        return true
    }

    /** The records the request's path names by ID. */
    private fun ids(request: HttpServletRequest): Map<String, UUID> =
        (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) as? Map<*, *>)
            .orEmpty()
            .entries
            .mapNotNull { (name, value) ->
                runCatching { UUID.fromString(value.toString()) }.getOrNull()?.let { name.toString() to it }
            }.toMap()
}
