package com.labos.platform.internal.web

import com.labos.platform.PatientLinkKind
import com.labos.platform.internal.patientpages.PatientPagesConfiguration
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.resource.PathResourceResolver
import java.time.Duration

/** Where the built staff web is (implementation guide §9.1), under `labos.platform.staff-web`. */
@ConfigurationProperties("labos.platform.staff-web")
data class StaffWebProperties(
    /** A folder holding the output of `vite build`, such as `file:/app/staff-web/`. */
    val location: String = "classpath:/staff-web/",
) {
    init {
        require(location.endsWith("/")) { "labos.platform.staff-web.location must end with /" }
    }
}

/**
 * Serves the staff web on the API's origin, so its session cookie and CSRF token need no CORS
 * (guide §9.1). Vite names assets by content hash, so browsers keep them for a year; the page
 * itself is revalidated on every load, so a release reaches each desk at its next load. Any other
 * path that isn't a file opens the app, so bookmarked screens work.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StaffWebProperties::class)
internal class StaffWebConfiguration(
    private val properties: StaffWebProperties,
    patientLinks: List<PatientLinkKind>,
) : WebMvcConfigurer {
    /** First path segments the server answers itself, which must never fall back to the app. */
    private val serverPaths: Set<String> = SERVER_PATHS + patientLinks.map { it.prefix } + PATIENT_PAGE_ASSETS

    /** The resource handler never resolves an empty path, so the root forwards to the page. */
    override fun addViewControllers(registry: ViewControllerRegistry) {
        registry.addViewController("/").setViewName("forward:/$APP_PAGE")
    }

    override fun addResourceHandlers(registry: ResourceHandlerRegistry) {
        registry
            .addResourceHandler("/assets/**")
            .addResourceLocations(properties.location + "assets/")
            .setCacheControl(CacheControl.maxAge(ASSET_LIFETIME).cachePublic().immutable())
        registry
            .addResourceHandler("/**")
            .addResourceLocations(properties.location)
            .setCacheControl(CacheControl.noCache())
            .resourceChain(true)
            .addResolver(AppRouteResolver(serverPaths))
    }

    /** Resolves a path that names no file, and belongs to no server endpoint, to the app's page. */
    private class AppRouteResolver(
        private val serverPaths: Set<String>,
    ) : PathResourceResolver() {
        override fun getResource(
            resourcePath: String,
            location: Resource,
        ): Resource? = super.getResource(resourcePath, location) ?: appPageFor(resourcePath, location)

        private fun appPageFor(
            resourcePath: String,
            location: Resource,
        ): Resource? {
            val isServerPath = resourcePath.substringBefore('/') in serverPaths
            val isFile = '.' in resourcePath.substringAfterLast('/')
            return if (isServerPath || isFile) null else super.getResource(APP_PAGE, location)
        }
    }

    private companion object {
        const val APP_PAGE = "index.html"
        val ASSET_LIFETIME: Duration = Duration.ofDays(365)

        val SERVER_PATHS = setOf("api", "actuator", "oauth2", "login", "logout", "error")
        val PATIENT_PAGE_ASSETS = PatientPagesConfiguration.ASSETS_PATH.trim('/')
    }
}
