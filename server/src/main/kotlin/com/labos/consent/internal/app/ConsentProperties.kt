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
)
