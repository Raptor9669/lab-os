package com.labos.quality.internal.web

import com.labos.quality.internal.web.api.model.QcViolationFilter
import org.springframework.core.convert.converter.Converter
import org.springframework.stereotype.Component

/** Reads the violation listing's status filter as the contract writes it. */
@Component
internal class QcViolationFilterConverter : Converter<String, QcViolationFilter> {
    override fun convert(source: String): QcViolationFilter = QcViolationFilter.forValue(source)
}
