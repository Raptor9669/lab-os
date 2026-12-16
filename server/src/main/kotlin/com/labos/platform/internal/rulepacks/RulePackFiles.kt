package com.labos.platform.internal.rulepacks

import com.labos.platform.EstablishmentRegistration
import org.springframework.core.io.Resource
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import tools.jackson.databind.DeserializationFeature
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue

/**
 * Reads the rule-packs, `rulepacks/<id>/<version>.yaml` on the classpath (ADR-045; see the files
 * for their rules). An unknown key, a missing one, a malformed value, or a file whose path doesn't
 * match the version it holds stops the server.
 */
internal object RulePackFiles {
    const val LOCATION = "classpath*:rulepacks/*/*.yaml"

    private val mapper =
        YAMLMapper
            .builder()
            .addModule(KotlinModule.Builder().build())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build()

    /** Every pack version under [location]. */
    fun readAll(location: String = LOCATION): List<RulePackVersion> =
        PathMatchingResourcePatternResolver()
            .getResources(location)
            .sortedBy { it.uri.toString() }
            .map(::read)

    fun read(resource: Resource): RulePackVersion {
        val path = resource.uri.toString()
        val document =
            try {
                resource.inputStream.use { mapper.readValue<PackDocument>(it) }
            } catch (cause: tools.jackson.core.JacksonException) {
                throw IllegalArgumentException("Rule-pack $path can't be read: ${cause.originalMessage}", cause)
            }
        val mistakes = document.mistakes()
        val expected = "/${document.id}/${document.version}.yaml"
        require(mistakes.isEmpty() && path.endsWith(expected)) {
            "Rule-pack $path is wrong:\n" +
                (mistakes + listOfNotNull("It must be at rulepacks$expected".takeUnless { path.endsWith(expected) }))
                    .joinToString("\n")
        }
        return RulePackVersion(
            id = document.id,
            version = document.version,
            name = document.name.trim(),
            extends = document.extends,
            states = document.states.toSet(),
            sources = document.sources.map { it.trim() },
            establishmentRegistration =
                document.establishmentRegistration?.let { registration ->
                    EstablishmentRegistration(
                        law = registration.law.trim(),
                        label = registration.label.trim(),
                        showOn = RulePackCatalogue.documents(registration.showOn),
                    )
                },
        )
    }

    private data class PackDocument(
        val id: String,
        val version: String,
        val name: String,
        val extends: String? = null,
        val states: List<String>,
        val sources: List<String>,
        val establishmentRegistration: RegistrationDocumentBlock? = null,
    ) {
        fun mistakes(): List<String> =
            buildList {
                if (!RulePackCatalogue.ID.matches(id)) add("id $id isn't like in-hr")
                if (!RulePackCatalogue.VERSION.matches(version)) add("version $version isn't like 2027.1")
                if (name.isBlank()) add("It has no name")
                extends?.let { if (!EXTENDS.matches(it)) add("extends $it isn't like in-national/2027.1") }
                states.filterNot(RulePackCatalogue.STATE::matches).forEach { add("state $it isn't an ISO 3166-2:IN code") }
                if (states.toSet().size != states.size) add("A state is named twice")
                if (sources.isEmpty() || sources.any { it.isBlank() }) add("Every pack cites its sources")
                establishmentRegistration?.let { registration ->
                    if (registration.law.isBlank() || registration.label.isBlank()) add("A registration names its law and label")
                    if (registration.showOn.isEmpty()) add("A registration is shown on a document")
                }
            }
    }

    private data class RegistrationDocumentBlock(
        val law: String,
        val label: String,
        val showOn: List<String>,
    )

    private val EXTENDS = Regex("^in-[a-z0-9]+(-[a-z0-9]+)*/[0-9]{4}\\.[0-9]{1,3}$")
}
