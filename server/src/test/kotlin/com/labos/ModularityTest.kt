package com.labos

import org.junit.jupiter.api.Test
import org.springframework.modulith.core.ApplicationModules
import org.springframework.modulith.docs.Documenter

/**
 * Module boundaries (implementation guide §5.1, §22.1). Fails on a dependency cycle, on a module
 * using another module's internals, and on a dependency a module hasn't declared.
 */
class ModularityTest {
    private val modules = ApplicationModules.of(LabOsApplication::class.java)

    @Test
    fun `modules respect their boundaries and declared dependencies`() {
        modules.verify()
    }

    @Test
    fun `module documentation is generated`() {
        Documenter(modules)
            .writeModulesAsPlantUml()
            .writeIndividualModulesAsPlantUml()
            .writeModuleCanvases()
    }
}
