package com.labos.consent.internal.db

import com.labos.consent.internal.domain.BreachNoticeDocument
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue

/**
 * Breach notices as the consent schema stores them, exactly as they were made: a JSON object for
 * one, and an array, one element per language, for the patients'. The module's own mapper, so the
 * stored form never changes with the web API's settings.
 */
internal object BreachJson {
    private val mapper =
        JsonMapper
            .builder()
            .addModule(KotlinModule.Builder().build())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()

    fun write(notice: BreachNoticeDocument): String = mapper.writeValueAsString(notice)

    fun read(json: String): BreachNoticeDocument = mapper.readValue(json)

    fun writeAll(notices: List<BreachNoticeDocument>): String = mapper.writeValueAsString(notices)

    fun readAll(json: String): List<BreachNoticeDocument> = mapper.readValue(json)
}
