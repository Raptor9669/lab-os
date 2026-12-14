package com.labos.integration.internal.app

import com.labos.integration.internal.domain.MessageTemplate
import com.labos.integration.internal.files.MessageTemplateFile
import org.springframework.core.io.ResourceLoader
import org.springframework.stereotype.Component

/** The message templates, read once at start-up; a file that breaks a rule stops the server. */
@Component
internal class MessageTemplates(
    properties: MessagingProperties,
    resourceLoader: ResourceLoader,
) {
    private val byKey: Map<String, MessageTemplate> =
        MessageTemplateFile.read(resourceLoader.getResource(properties.templates)).associateBy { it.key }

    fun find(key: String): MessageTemplate? = byKey[key]
}
