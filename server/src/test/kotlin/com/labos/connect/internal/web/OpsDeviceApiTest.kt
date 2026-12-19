package com.labos.connect.internal.web

import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestDevices
import com.labos.test.TestLabs
import com.labos.test.TestSignIn
import com.labos.testkit.Verifies
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.util.UUID

/** Our team sees each lab's devices and their status in the ops console (ADR-035). */
@IntegrationTest
@Verifies("REQ-CONN-011")
internal class OpsDeviceApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val signIn: TestSignIn,
        private val labs: TestLabs,
        private val devices: TestDevices,
    ) {
        @Test
        fun `an operator sees a lab's devices, as its lab admin does, and no other lab's`() {
            val lab = labs.tenants.create()
            val other = labs.tenants.create()
            val agent = devices.agent(lab, labs.staff(lab, StandardRole.LAB_ADMIN), name = "Front desk PC")
            devices.agent(other, labs.staff(other, StandardRole.LAB_ADMIN), name = "Other lab PC")

            mvc.get(path(lab.tenantId.value)) { with(signIn.asOperator()) }.andExpect {
                status { isOk() }
                jsonPath("$.items.length()") { value(1) }
                jsonPath("$.items[0].id") { value(agent.deviceId.toString()) }
                jsonPath("$.items[0].name") { value("Front desk PC") }
                jsonPath("$.items[0].site.code") { value("MAIN") }
                jsonPath("$.items[0].status") { value("offline") }
            }
        }

        @Test
        fun `only our team sees them, and only for a lab that exists`() {
            val lab = labs.tenants.create()

            mvc.get(path(UUID.randomUUID())) { with(signIn.asOperator()) }.andExpect { status { isNotFound() } }
            mvc.get(path(lab.tenantId.value)) { with(labs.staff(lab, StandardRole.LAB_ADMIN)) }.andExpect {
                status { is4xxClientError() }
            }
        }

        private fun path(lab: UUID) = "/ops/v1/connect/labs/$lab/devices"
    }
