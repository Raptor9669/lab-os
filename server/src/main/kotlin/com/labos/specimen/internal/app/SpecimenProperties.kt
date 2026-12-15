package com.labos.specimen.internal.app

import com.labos.specimen.internal.domain.SampleId
import org.springframework.boot.context.properties.ConfigurationProperties

/** The specimen module's settings, under `labos.specimen`. */
@ConfigurationProperties("labos.specimen")
data class SpecimenProperties(
    /** How many serials a site's sample-ID block holds (ADR-041). */
    val blockSize: Int,
) {
    init {
        require(blockSize in 1..SampleId.MAX_SERIAL) { "labos.specimen.block-size must be from 1 to ${SampleId.MAX_SERIAL}" }
    }
}
