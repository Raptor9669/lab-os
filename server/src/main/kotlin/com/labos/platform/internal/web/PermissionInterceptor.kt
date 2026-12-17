package com.labos.platform.internal.web

import com.labos.platform.ActorContext
import com.labos.platform.ActorType
import com.labos.platform.NoPermissionRequired
import com.labos.platform.PermissionDenied
import com.labos.platform.Policy
import com.labos.platform.Requires
import com.labos.platform.TenantContext
import com.labos.platform.TenantNotSelected
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.HandlerInterceptor

/**
 * Enforces each controller method's [Requires] before it runs (implementation guide §8.4). A method
 * of ours with none of [Requires], [NoPermissionRequired] and [SharedDeviceCredential] is refused; the ArchUnit test stops one
 * from being merged in the first place.
 */
internal class PermissionInterceptor(
    private val policy: Policy,
) : HandlerInterceptor {
    override fun preHandle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any,
    ): Boolean {
        if (handler !is HandlerMethod || !isOurs(handler)) return true
        val requires = handler.getMethodAnnotation(Requires::class.java)
        if (requires != null) {
            // Operators act on labs one at a time inside each use case, never in a chosen lab (ADR-035).
            val operator = ActorContext.currentOrNull()?.type == ActorType.OPERATOR
            if (!operator && TenantContext.currentOrNull() == null) throw TenantNotSelected()
            policy.require(requires.permission, requires.purpose)
        } else if (!handler.hasMethodAnnotation(NoPermissionRequired::class.java) &&
            !handler.hasMethodAnnotation(SharedDeviceCredential::class.java)
        ) {
            log.error("{} declares no permission, so it is refused", handler.shortLogMessage)
            throw PermissionDenied("undeclared")
        }
        return true
    }

    /** Spring's own handlers, such as the error page, have no permissions to declare. */
    private fun isOurs(handler: HandlerMethod): Boolean = handler.beanType.packageName.startsWith(BASE_PACKAGE)

    private companion object {
        const val BASE_PACKAGE = "com.labos"
        val log = LoggerFactory.getLogger(PermissionInterceptor::class.java)
    }
}
