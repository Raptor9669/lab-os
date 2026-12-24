package com.labos.catalog.internal.web

import com.labos.catalog.DisplayUnit
import com.labos.catalog.internal.domain.BaseTest
import com.labos.catalog.internal.domain.TestMapping
import com.labos.catalog.internal.web.api.model.MappingStatus
import org.springframework.core.convert.converter.Converter
import org.springframework.stereotype.Component
import com.labos.catalog.internal.web.api.model.BaseTest as BaseTestView
import com.labos.catalog.internal.web.api.model.TestMapping as TestMappingView

internal fun BaseTest.toView(): BaseTestView =
    BaseTestView(
        code = code,
        name = name,
        loinc = loinc,
        specimen = specimenName,
        unit = unit,
        displayUnits = DisplayUnit.of(unit).map { it.label }.takeIf { it.isNotEmpty() },
    )

internal fun TestMapping.toView(baseTest: BaseTest?): TestMappingView =
    TestMappingView(
        id = id,
        labCode = labCode,
        labName = labName,
        status = MappingStatus.forValue(status.code),
        suggested = suggested,
        version = version,
        baseTest = baseTest?.toView(),
        reviewNote = reviewNote,
    )

/** Reads `?status=proposed` as the contract spells it, not as the enum's name. */
@Component
internal class MappingStatusConverter : Converter<String, MappingStatus> {
    override fun convert(source: String): MappingStatus = MappingStatus.forValue(source)
}
