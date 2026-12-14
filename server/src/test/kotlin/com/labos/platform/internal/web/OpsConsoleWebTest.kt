package com.labos.platform.internal.web

import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.testkit.Verifies
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

/**
 * The ops console's host serves the ops console build in `src/test/resources/ops-console`, and
 * every other host the staff web's, in `src/test/resources/staff-web` (ADR-035).
 */
@IntegrationTest
@Verifies("REQ-PLAT-015")
class OpsConsoleWebTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val signIn: TestSignIn,
    ) {
        @ParameterizedTest
        @ValueSource(strings = ["/index.html", "/labs", "/labs/new", "/labs/0b4f6c1e-3a52-4d8e-9a77-2f1d5c8e6b90"])
        fun `the ops host's screens open the ops console, which every load revalidates`(path: String) {
            mvc
                .get(path) {
                    with(signIn.onOpsHost())
                    accept(MediaType.TEXT_HTML)
                }.andExpect {
                    status { isOk() }
                    content { string(containsString("<div id=\"ops-root\"></div>")) }
                    header { string("Cache-Control", "no-cache") }
                }
        }

        @Test
        fun `each host serves its own app's assets, and only its own`() {
            mvc.get("/assets/ops-7c2e4d.js") { with(signIn.onOpsHost()) }.andExpect {
                status { isOk() }
                header { string("Cache-Control", "max-age=31536000, public, immutable") }
                content { string(containsString("ops-test")) }
            }
            mvc.get("/assets/app-3f9a1c.js") { with(signIn.onOpsHost()) }.andExpect { status { isNotFound() } }
            mvc.get("/assets/ops-7c2e4d.js").andExpect { status { isNotFound() } }
            mvc.get("/labs") { accept(MediaType.TEXT_HTML) }.andExpect {
                status { isOk() }
                content { string(not(containsString("ops-root"))) }
            }
        }

        @Test
        fun `ops API paths never fall back to the app`() {
            mvc
                .get("/ops/v1/saas/nothing-here") {
                    with(signIn.asOperator())
                    accept(MediaType.TEXT_HTML, MediaType.ALL)
                }.andExpect {
                    status { isNotFound() }
                    content { string(not(containsString("ops-root"))) }
                }
        }
    }
