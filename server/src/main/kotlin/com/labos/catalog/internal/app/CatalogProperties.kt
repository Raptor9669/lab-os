package com.labos.catalog.internal.app

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.core.io.Resource

/** The catalog module's settings, under `labos.catalog`. */
@ConfigurationProperties("labos.catalog")
data class CatalogProperties(
    /** The base catalogue: catalog/base/tests.csv, which ships inside the server. */
    val baseCatalogue: Resource,
)
