package com.labos.platform.internal.rulepacks

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration(proxyBeanMethods = false)
internal class RulePackConfiguration {
    /** The rule-packs, from the versioned files every cell takes (ADR-045). A mistake in them stops the server. */
    @Bean
    fun rulePackCatalogue(): RulePackCatalogue = RulePackCatalogue(RulePackFiles.readAll())
}
