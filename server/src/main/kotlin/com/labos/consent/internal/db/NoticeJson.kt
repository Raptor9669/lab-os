package com.labos.consent.internal.db

import com.labos.consent.internal.domain.NoticeText
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
import java.security.MessageDigest
import java.util.HexFormat

/**
 * Notice texts as the consent schema stores them: a JSON array, one element per language. The
 * module's own mapper, so the stored form never changes with the web API's settings.
 */
internal object NoticeJson {
    private val mapper =
        JsonMapper
            .builder()
            .addModule(KotlinModule.Builder().build())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()

    fun write(texts: List<NoticeText>): String = mapper.writeValueAsString(texts)

    fun read(json: String): List<NoticeText> = mapper.readValue(json)

    /** The SHA-256 of [json]'s UTF-8 bytes, in hex: what notice_version's check computes too. */
    fun sha256(json: String): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.toByteArray()))
}
