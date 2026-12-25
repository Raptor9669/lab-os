package com.labos.platform.internal.web

import com.labos.platform.PatientLinkKind
import com.labos.platform.Policy
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.http.ProblemDetail
import org.springframework.http.converter.HttpMessageConverters
import org.springframework.http.converter.json.ProblemDetailJacksonMixin
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import tools.jackson.databind.module.SimpleModule

@Configuration(proxyBeanMethods = false)
internal class WebConfiguration(
    private val policy: Policy,
    private val supportViews: SupportViews,
    private val patientLinks: List<PatientLinkKind>,
    private val problemPages: ProblemPages,
) : WebMvcConfigurer {
    override fun configureMessageConverters(builder: HttpMessageConverters.ServerBuilder) {
        builder.addCustomConverter(ProblemPageConverter(problemPages))
    }

    /** The API, and the pages patients open from the lab's links, which check permissions alike. */
    override fun addInterceptors(registry: InterceptorRegistry) {
        val patientPages = patientLinks.map { "/${it.prefix}/**" }
        registry.addInterceptor(PermissionInterceptor(policy)).addPathPatterns(listOf("/api/**") + patientPages)
        registry.addInterceptor(SupportViewInterceptor(supportViews)).addPathPatterns("/api/**")
    }
}

/**
 * The parts of the web layer that need nothing of ours. They are apart from [WebConfiguration], whose
 * audit log needs the JSON mapper that [problemDetailJson] shapes.
 */
@Configuration(proxyBeanMethods = false)
internal class HttpConfiguration {
    /** First of all filters, so even a request the security filters refuse has an ID. */
    @Bean
    fun requestIdFilter(): FilterRegistrationBean<RequestIdFilter> =
        FilterRegistrationBean(RequestIdFilter()).apply { order = Ordered.HIGHEST_PRECEDENCE }

    /**
     * Writes a problem's extra members, such as `code`, at the top level as RFC 9457 requires,
     * for responses from Spring MVC and from filters alike.
     */
    @Bean
    fun problemDetailJson(): JsonMapperBuilderCustomizer =
        JsonMapperBuilderCustomizer { builder -> builder.addMixIn(ProblemDetail::class.java, ProblemDetailJacksonMixin::class.java) }

    /** Keeps a list of unique items in the order it was sent, since a problem names an item by its place, as `items[0]`. */
    @Bean
    fun orderedSetsJson(): JsonMapperBuilderCustomizer =
        JsonMapperBuilderCustomizer { builder ->
            builder.addModule(SimpleModule("ordered-sets").addAbstractTypeMapping(Set::class.java, LinkedHashSet::class.java))
        }
}
