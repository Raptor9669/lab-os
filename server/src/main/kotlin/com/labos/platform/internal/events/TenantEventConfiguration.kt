package com.labos.platform.internal.events

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.TenantContext
import com.labos.platform.TenantEvent
import com.labos.platform.TenantEventListener
import org.aopalliance.intercept.MethodInterceptor
import org.aopalliance.intercept.MethodInvocation
import org.springframework.aop.Advisor
import org.springframework.aop.support.DefaultPointcutAdvisor
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut
import org.springframework.beans.factory.config.BeanDefinition
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Role
import org.springframework.scheduling.annotation.EnableAsync

/**
 * Runs every [TenantEventListener] method inside its event's tenant (implementation guide §5.4).
 *
 * The listener runs on an executor thread, which carries no tenant, so this advice binds the
 * tenant from the event, and the system as the actor, before the method runs. Spring's async
 * advice is applied first, so the binding happens on the thread that does the work.
 */
@Configuration(proxyBeanMethods = false)
@EnableAsync
// Infrastructure, like Spring's own advisor configurations: the auto-proxy creator needs the
// advisor before other beans exist, so this configuration is created too early to be post-processed.
@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
internal class TenantEventConfiguration {
    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    fun tenantEventListenerAdvisor(): Advisor =
        DefaultPointcutAdvisor(
            AnnotationMatchingPointcut.forMethodAnnotation(TenantEventListener::class.java),
            TenantEventInterceptor(),
        )
}

internal class TenantEventInterceptor : MethodInterceptor {
    override fun invoke(invocation: MethodInvocation): Any? {
        val event =
            invocation.arguments.singleOrNull() as? TenantEvent
                ?: error("${invocation.method} is a @TenantEventListener, so it takes exactly one TenantEvent")
        return TenantContext.runAs(event.tenantId) {
            ActorContext.runAs(Actor.SYSTEM) { invocation.proceed() }
        }
    }
}
