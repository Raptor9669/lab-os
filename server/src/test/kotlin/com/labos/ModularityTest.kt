package com.labos

import com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage
import org.junit.jupiter.api.Test
import org.springframework.modulith.core.ApplicationModules
import org.springframework.modulith.docs.Documenter

/**
 * Module boundaries (implementation guide §5.1, §22.1). Fails on a dependency cycle, on a module
 * using another module's internals, and on a dependency a module hasn't declared.
 *
 * The libraries in libs/ share the `com.labos` namespace, so their packages would be taken for
 * modules, or for parts of one: the ASTM library for a module of its own, and the Lab Connect
 * protocol for part of connect. They are libraries any module may use, like the contracts, so
 * they are left out; the server's modules are all checked.
 */
class ModularityTest {
    private val modules = ApplicationModules.of(LabOsApplication::class.java, resideInAnyPackage(*LIBRARIES))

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

    private companion object {
        /** libs/astm and libs/connect-protocol. */
        val LIBRARIES = arrayOf("com.labos.astm..", "com.labos.connect.protocol..")
    }
}
