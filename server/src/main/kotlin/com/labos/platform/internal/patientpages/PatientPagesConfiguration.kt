package com.labos.platform.internal.patientpages

import com.labos.platform.PatientLinkKind
import com.labos.platform.PatientLinkToken
import com.labos.platform.PatientPages
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.CacheControl
import org.springframework.stereotype.Component
import org.springframework.web.servlet.LocaleResolver
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver
import java.net.URI
import java.time.Duration
import java.util.Locale

/** The pages patients open from the lab's links (ADR-031), under `labos.platform.patient-pages`. */
@ConfigurationProperties("labos.platform.patient-pages")
data class PatientPageProperties(
    /** Where patients open the pages, such as `https://c.example.in`: the start of every link. */
    val baseUrl: URI,
    /** The languages the pages' own words come in; a notice may come in fewer. English comes first. */
    val languages: List<String> = listOf("en", "hi"),
) {
    init {
        require(baseUrl.isAbsolute && baseUrl.scheme in setOf("https", "http")) { "patient-pages.base-url must be an http(s) URL" }
        require(baseUrl.rawPath.isNullOrEmpty() && baseUrl.rawQuery == null) { "patient-pages.base-url is a scheme and host only" }
        require(languages.firstOrNull() == ENGLISH) { "patient-pages.languages starts with en" }
        require(baseUrl.toString().length <= MAX_BASE_URL_LENGTH) {
            "patient-pages.base-url holds at most $MAX_BASE_URL_LENGTH characters, so a link fits in a text message"
        }
    }

    private companion object {
        const val ENGLISH = "en"

        /** A link in a text message, registered on DLT as three variables of 30 characters (guide §12.3). */
        const val MAX_LINK_LENGTH = 90

        /** What is left of a link after `/c/` and the token. */
        const val MAX_BASE_URL_LENGTH = MAX_LINK_LENGTH - "/c/".length - PatientLinkToken.LENGTH
    }
}

/**
 * Patient pages are HTML rendered on the server with Thymeleaf, from `templates/`, each module's
 * under its own folder (guide §9.1, ADR-013). This serves their one stylesheet and chooses their
 * language. Their security is in `PatientPagesSecurity`.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PatientPageProperties::class)
internal class PatientPagesConfiguration(
    private val properties: PatientPageProperties,
) : WebMvcConfigurer {
    override fun addResourceHandlers(registry: ResourceHandlerRegistry) {
        registry
            .addResourceHandler("$ASSETS_PATH/**")
            .addResourceLocations(ASSETS_LOCATION)
            .setCacheControl(CacheControl.maxAge(ASSET_LIFETIME).cachePublic())
    }

    /** The language a page chose for itself, otherwise the browser's, from the pages' languages. */
    @Bean
    fun localeResolver(): LocaleResolver = PatientPageLocaleResolver(properties.languages.map(Locale::forLanguageTag))

    companion object {
        /** The pages' stylesheet and images, as `/patient-pages/...`. */
        const val ASSETS_PATH = "/patient-pages"
        const val ASSETS_LOCATION = "classpath:/patient-pages/static/"
        private val ASSET_LIFETIME: Duration = Duration.ofHours(1)
    }
}

@Component
internal class PatientPageLinks(
    private val properties: PatientPageProperties,
) : PatientPages {
    override fun link(
        kind: PatientLinkKind,
        token: PatientLinkToken,
    ): String = "${properties.baseUrl}/${kind.prefix}/${token.value}"

    override fun showIn(
        request: HttpServletRequest,
        language: String,
    ) {
        request.setAttribute(PatientPageLocaleResolver.LANGUAGE, Locale.forLanguageTag(language))
    }

    override fun clientAddress(request: HttpServletRequest): String = request.remoteAddr
}

/**
 * Staff screens translate on the client, so only patient pages need a server-side locale. A page
 * that knows the patient's language sets it through [PatientPages.showIn]; any other page, such as
 * an expired link's, follows the browser's Accept-Language among [languages].
 */
internal class PatientPageLocaleResolver(
    languages: List<Locale>,
) : LocaleResolver {
    private val browsers =
        AcceptHeaderLocaleResolver().apply {
            supportedLocales = languages
            setDefaultLocale(languages.first())
        }

    override fun resolveLocale(request: HttpServletRequest): Locale =
        request.getAttribute(LANGUAGE) as? Locale ?: browsers.resolveLocale(request)

    override fun setLocale(
        request: HttpServletRequest,
        response: HttpServletResponse?,
        locale: Locale?,
    ): Unit = throw UnsupportedOperationException("A patient page sets its language with PatientPages.showIn")

    companion object {
        val LANGUAGE: String = PatientPageLocaleResolver::class.java.name + ".language"
    }
}
