package com.labos.specimen.internal.web

import com.labos.specimen.internal.web.api.model.WaitingStep
import org.springframework.core.convert.converter.Converter
import org.springframework.stereotype.Component

/** Reads the step samples wait for as the contract writes it. */
@Component
internal class WaitingStepConverter : Converter<String, WaitingStep> {
    override fun convert(source: String): WaitingStep = WaitingStep.forValue(source)
}
