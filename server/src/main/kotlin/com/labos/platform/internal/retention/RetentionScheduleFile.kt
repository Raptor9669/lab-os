package com.labos.platform.internal.retention

import com.labos.platform.RetentionEntry
import com.labos.platform.RetentionSchedule
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.io.Resource
import tools.jackson.core.JacksonException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue

/**
 * Reads the retention schedule, platform/retention-schedule.yaml (its format is described at the
 * top of the file). A file that can't be read or breaks a rule stops the server, naming every
 * problem in it.
 */
internal object RetentionScheduleFile {
    private val KEY_FORMAT = Regex("^[a-z][a-z0-9-]{0,63}$")
    private val LANGUAGE_FORMAT = Regex("^[a-z]{2,3}$")

    private val mapper =
        YAMLMapper
            .builder()
            .addModule(KotlinModule.Builder().build())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()

    fun read(resource: Resource): List<RetentionEntry> {
        val document =
            try {
                resource.inputStream.use { mapper.readValue<ScheduleDocument>(it) }
            } catch (e: JacksonException) {
                throw IllegalStateException("Retention schedule ${resource.description} can't be read: ${e.originalMessage}", e)
            }
        val problems = problemsIn(document.entries)
        check(problems.isEmpty()) { "Retention schedule ${resource.description} is invalid:\n" + problems.joinToString("\n") { "  $it" } }
        return document.entries
    }

    private fun problemsIn(entries: List<RetentionEntry>): List<String> =
        buildList {
            if (entries.isEmpty()) add("it has no entries")
            entries
                .groupBy { it.key }
                .filterValues { it.size > 1 }
                .keys
                .forEach { add("$it appears more than once") }
            entries.forEach { entry ->
                val key = entry.key
                if (!KEY_FORMAT.matches(key)) add("$key: the key must be lower-case letters, digits and hyphens")
                entry.keptFor?.let { if (it.isNegative || it.isZero) add("$key: keptFor must be a positive period") }
                listOf("record" to entry.record, "period" to entry.period, "basis" to entry.basis).forEach { (field, texts) ->
                    if (RetentionEntry.DEFAULT_LANGUAGE !in texts) add("$key: $field.en is missing")
                    texts.forEach { (language, text) ->
                        if (!LANGUAGE_FORMAT.matches(language)) add("$key: $field.$language: $language is not a language code")
                        if (text.isBlank()) add("$key: $field.$language is blank")
                    }
                }
            }
        }

    private data class ScheduleDocument(
        val entries: List<RetentionEntry>,
    )
}

@Configuration(proxyBeanMethods = false)
internal class RetentionConfiguration {
    @Bean
    fun retentionSchedule(
        @Value("classpath:platform/retention-schedule.yaml") resource: Resource,
    ): RetentionSchedule {
        val read = RetentionScheduleFile.read(resource)
        return object : RetentionSchedule {
            override val entries: List<RetentionEntry> = read
        }
    }
}
