package com.labos.saas.internal.catalogue

import com.labos.saas.internal.domain.PlanVersion
import org.springframework.core.io.Resource
import tools.jackson.databind.DeserializationFeature
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
import java.time.LocalDate

/**
 * Reads the plan catalogue, `saas/plans.yaml` (see the file for its rules). An unknown key, a
 * missing one, or a limit that is neither a whole number nor `unlimited` stops the server.
 */
internal object PlanCatalogueFile {
    private val mapper =
        YAMLMapper
            .builder()
            .addModule(KotlinModule.Builder().build())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()

    fun read(resource: Resource): List<PlanVersion> {
        val document = resource.inputStream.use { mapper.readValue<CatalogueDocument>(it) }
        return document.plans.flatMap { plan ->
            plan.versions.map { version ->
                PlanVersion(
                    plan = plan.code,
                    version = version.version,
                    tier = plan.tier,
                    publishedOn = version.published,
                    features = version.features.toSet(),
                    limits = version.limits.mapValues { (limit, value) -> limitValue(plan.code, limit, value) },
                )
            }
        }
    }

    private fun limitValue(
        plan: String,
        limit: String,
        value: Any,
    ): Long? =
        when {
            value == PlanVersion.UNLIMITED -> null
            value is Int || value is Long -> (value as Number).toLong()
            else -> error("Plan $plan sets $limit to $value; a limit is a whole number or ${PlanVersion.UNLIMITED}")
        }

    private data class CatalogueDocument(
        val plans: List<PlanDocument>,
    )

    private data class PlanDocument(
        val code: String,
        val tier: Int,
        val versions: List<VersionDocument>,
    )

    private data class VersionDocument(
        val version: Int,
        val published: LocalDate,
        val features: List<String>,
        val limits: Map<String, Any>,
    )
}
