package com.labos.consent.internal.app

import org.springframework.boot.context.properties.ConfigurationProperties

/** The consent module's settings, under `labos.consent`. */
@ConfigurationProperties("labos.consent")
data class ConsentProperties(
    /**
     * Where the notice templates are, as a resource pattern: consent/notices/<template>/<version>.yaml,
     * which ship inside the server (see the README there).
     */
    val noticeTemplates: String,
    /**
     * Where the breach notice templates are, as a resource pattern:
     * consent/breach-notices/<template>/<version>.yaml, which ship inside the server (see the README there).
     */
    val breachNoticeTemplates: String,
    /** The processing description the records of processing are generated from: consent/processing.yaml (ADR-034). */
    val processingDescription: String,
)
