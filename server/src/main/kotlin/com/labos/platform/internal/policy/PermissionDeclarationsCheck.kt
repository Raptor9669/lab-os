package com.labos.platform.internal.policy

import com.labos.platform.Requires
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.context.ApplicationContext
import org.springframework.stereotype.Component
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping

/**
 * Stops the server from starting when a controller method's [Requires] names a permission no
 * module defines, or a purpose the permission doesn't allow. Such a method could never be called,
 * so the mistake shows at start-up rather than as a 403 in production.
 */
@Component
internal class PermissionDeclarationsCheck(
    private val context: ApplicationContext,
    private val policy: PolicyService,
) : SmartInitializingSingleton {
    override fun afterSingletonsInstantiated() {
        val mistakes =
            context
                .getBeansOfType(RequestMappingHandlerMapping::class.java)
                .values
                .flatMap { it.handlerMethods.values }
                .mapNotNull { handler -> handler.getMethodAnnotation(Requires::class.java)?.let { handler.shortLogMessage to it } }
                .mapNotNull { (method, requires) -> mistakeIn(requires)?.let { "$method: $it" } }
        check(mistakes.isEmpty()) { "Invalid permission declarations:\n" + mistakes.joinToString("\n") }
    }

    private fun mistakeIn(requires: Requires): String? {
        val definition = policy.definition(requires.permission) ?: return "no module defines ${requires.permission}"
        return if (requires.purpose in definition.purposes) null else "${requires.permission} can't be used for ${requires.purpose.code}"
    }
}
