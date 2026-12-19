package com.labos.platform.internal.web

import com.labos.platform.PatientLinkKind
import com.labos.platform.PublicPageKind
import com.labos.platform.internal.patientpages.PatientPagesConfiguration
import com.labos.platform.internal.security.OpsConsoleProperties
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.core.io.Resource
import org.springframework.core.io.ResourceLoader
import org.springframework.http.CacheControl
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.resource.PathResourceResolver
import org.springframework.web.servlet.resource.ResourceResolverChain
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
 * Serves the browser apps on the API's origin, so their session cookie and CSRF token need no
 * CORS (guide §9.1): the ops console on its own host (ADR-035), and the staff web on every other.
 * Vite names assets by content hash, so browsers keep them for a year; the page itself is
 * revalidated on every load, so a release reaches each desk at its next load. Any other path
 * that isn't a file opens the app, so bookmarked screens work.
 *
 * Which app a path resolves to depends on the host, so resolved paths are never cached by path.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StaffWebProperties::class)
internal class BrowserAppsConfiguration(
    staffWeb: StaffWebProperties,
    opsConsole: OpsConsoleProperties,
    patientLinks: List<PatientLinkKind>,
    publicPages: List<PublicPageKind>,
    resources: ResourceLoader,
) : WebMvcConfigurer {
    private val locations = listOf(staffWeb.location, opsConsole.location)
    private val apps = BrowserApps(resources.getResource(staffWeb.location), resources.getResource(opsConsole.location), opsConsole.host)

    /** First path segments the server answers itself, which must never fall back to an app. */
    private val serverPaths: Set<String> =
        SERVER_PATHS + patientLinks.map { it.prefix } + publicPages.map { it.prefix } + PATIENT_PAGE_ASSETS

    /** The resource handler never resolves an empty path, so the root forwards to the page. */
    override fun addViewControllers(registry: ViewControllerRegistry) {
        registry.addViewController("/").setViewName("forward:/$APP_PAGE")
    }

    override fun addResourceHandlers(registry: ResourceHandlerRegistry) {
        registry
            .addResourceHandler("/$ASSETS/**")
            // Both apps' folders, as the only places a path may resolve to; the resolver picks one.
            .addResourceLocations(*locations.map { "$it$ASSETS/" }.toTypedArray())
            .setCacheControl(CacheControl.maxAge(ASSET_LIFETIME).cachePublic().immutable())
            .resourceChain(false)
            .addResolver(AppFileResolver(apps) { it.createRelative("$ASSETS/") })
        registry
            .addResourceHandler("/**")
            .addResourceLocations(*locations.toTypedArray())
            .setCacheControl(CacheControl.noCache())
            .resourceChain(false)
            .addResolver(AppRouteResolver(apps, serverPaths))
    }

    /** The two apps' built files, and the host that gets the ops console. */
    private class BrowserApps(
        private val staffWeb: Resource,
        private val opsConsole: Resource,
        private val opsHost: String,
    ) {
        fun rootFor(request: HttpServletRequest?): Resource =
            if (request?.serverName.equals(opsHost, ignoreCase = true)) opsConsole else staffWeb
    }

    /** Resolves a path among the files of the request's app, under [folder] of its root. */
    private open class AppFileResolver(
        private val apps: BrowserApps,
        private val folder: (Resource) -> Resource = { it },
    ) : PathResourceResolver() {
        override fun resolveResourceInternal(
            request: HttpServletRequest?,
            requestPath: String,
            locations: List<Resource>,
            chain: ResourceResolverChain,
        ): Resource? = super.resolveResourceInternal(request, requestPath, listOf(folder(apps.rootFor(request))), chain)
    }

    /** Resolves a path that names no file, and belongs to no server endpoint, to the app's page. */
    private class AppRouteResolver(
        apps: BrowserApps,
        private val serverPaths: Set<String>,
    ) : AppFileResolver(apps) {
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
        const val ASSETS = "assets"
        val ASSET_LIFETIME: Duration = Duration.ofDays(365)

        val SERVER_PATHS = setOf("api", "ops", "actuator", "oauth2", "login", "logout", "error", "support")
        val PATIENT_PAGE_ASSETS = PatientPagesConfiguration.ASSETS_PATH.trim('/')
    }
}
