package com.labos.consent.internal.web

import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.testkit.Verifies
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.time.Duration

/** An open breach is on every screen of the lab admin's until it is closed (ADR-150). */
@IntegrationTest
@Verifies("REQ-PLAT-032")
internal class BreachAttentionTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val scenes: ConsentScenes,
        private val breaches: BreachScenes,
    ) {
        @Test
        fun `an open breach waits for the admin, with CERT-In's limit first, and a drill doesn't`() {
            val scene = scenes.scene()
            breaches.reported(scene.admin, drill = true)
            attention(scene.admin).andExpect {
                jsonPath("$.items[*].kind") { value(not(hasItem("breach-open"))) }
                jsonPath("$.items[*].kind") { value(not(hasItem("set-up-notice"))) }
            }

            breaches.reported(scene.admin, ago = Duration.ofHours(7))

            attention(scene.admin).andExpect {
                jsonPath("$.items[0].kind") { value("breach-open") }
                jsonPath("$.items[0].count") { value(1) }
                jsonPath("$.items[0].dueAt") { exists() }
            }
            attention(scene.desk).andExpect { jsonPath("$.items.length()") { value(0) } }
            attention(scenes.staff(scenes.scene().lab, StandardRole.LAB_ADMIN)).andExpect {
                jsonPath("$.items[*].kind") { value(not(hasItem("breach-open"))) }
            }
        }

        private fun attention(staff: RequestPostProcessor) =
            mvc.get("/api/v1/platform/attention") { with(staff) }.andExpect { status { isOk() } }
    }
