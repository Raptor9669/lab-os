package com.labos.orders.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.util.UUID

/** A visit's prescriptions, kept unchanged as long as the report (ADR-058). */
@IntegrationTest
internal class PrescriptionApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
    ) {
        @Test
        @Verifies("REQ-ORDR-007")
        fun `the desk attaches a photo and a PDF of the slip, and those who see the visit open each as attached`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)

            val photo =
                attach(desk, visit, JPEG).andExpect {
                    status { isCreated() }
                    jsonPath("$.visitId") { value(visit.toString()) }
                    jsonPath("$.contentType") { value("image/jpeg") }
                    jsonPath("$.sizeBytes") { value(JPEG.size) }
                    jsonPath("$.attachedAt") { exists() }
                    jsonPath("$.attachedByName") { exists() }
                }.id()
            val pdf =
                attach(desk, visit, PDF, filename = "slip.jpg").andExpect {
                    status { isCreated() }
                    jsonPath("$.contentType") { value("application/pdf") }
                }.id()
            attach(desk, visit, JPEG).andExpect {
                status { isCreated() }
                jsonPath("$.id") { value(photo.toString()) }
            }

            val technologist = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            mvc.get("$VISITS/$visit/prescriptions") { with(technologist) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].id") { value(contains(photo.toString(), pdf.toString())) }
                jsonPath("$.maxFiles") { value(5) }
            }
            val opened =
                mvc.get("$VISITS/$visit/prescriptions/$photo/file") { with(technologist) }.andExpect {
                    status { isOk() }
                    content { contentType("image/jpeg") }
                    header { string("Cache-Control", "no-store, private") }
                    header { string("X-Content-Type-Options", "nosniff") }
                    header { string("Content-Security-Policy", "sandbox; default-src 'none'; img-src 'self'; style-src 'unsafe-inline'") }
                    header { string("Content-Disposition", "inline; filename=\"prescription-$photo.jpg\"") }
                }
            opened.andReturn().response.contentAsByteArray shouldBe JPEG
            mvc.get("$VISITS/$visit/prescriptions/$pdf/file") { with(technologist) }.andExpect {
                status { isOk() }
                content { contentType("application/pdf") }
                content { bytes(PDF) }
            }
            labs.audited(lab.tenant, "orders.prescription") shouldContainExactly
                listOf(
                    "orders.prescription.attached",
                    "orders.prescription.attached",
                    "orders.prescription.viewed",
                    "orders.prescription.viewed",
                )
        }

        @Test
        @Verifies("REQ-ORDR-007")
        fun `a file that is empty, too large or not a photo or PDF is refused, and so is a sixth`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)

            attach(desk, visit, ByteArray(0)).andExpect { refused("Empty") }
            attach(desk, visit, "<html><script>alert(1)</script>".toByteArray(), filename = "slip.jpg").andExpect { refused("Type") }
            attach(desk, visit, JPEG + ByteArray(10 * 1024 * 1024)).andExpect { refused("Size") }
            repeat(5) { attach(desk, visit, JPEG + byteArrayOf(it.toByte())).andExpect { status { isCreated() } } }
            attach(desk, visit, PNG).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("ORDERS_PRESCRIPTIONS_FULL") }
            }
            mvc.get("$VISITS/$visit/prescriptions") { with(desk) }.andExpect { jsonPath("$.items.length()") { value(5) } }
        }

        @Test
        @Verifies("REQ-ORDR-007")
        fun `a visit at another site or in another lab has no prescriptions to attach or open, and the technologist attaches none`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)
            val photo = attach(desk, visit, JPEG).id()

            val elsewhere = labs.staff(lab.tenant, StandardRole.FRONT_DESK, labs.addSite(lab.tenant, "KOTH"))
            attach(elsewhere, visit, PNG).andExpect { status { isNotFound() } }
            mvc.get("$VISITS/$visit/prescriptions/$photo/file") { with(elsewhere) }.andExpect { status { isNotFound() } }

            val other = labs.withPricedTests()
            val otherDesk = labs.staff(other.tenant, StandardRole.FRONT_DESK)
            mvc.get("$VISITS/$visit/prescriptions") { with(otherDesk) }.andExpect { status { isNotFound() } }
            mvc.get("$VISITS/$visit/prescriptions/$photo/file") { with(otherDesk) }.andExpect { status { isNotFound() } }

            attach(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), visit, PNG).andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_PERMISSION_DENIED") }
            }
            labs.audited(lab.tenant, "orders.prescription") shouldContainExactly listOf("orders.prescription.attached")
        }

        private fun attach(
            staff: RequestPostProcessor,
            visit: UUID,
            content: ByteArray,
            filename: String = "slip.jpg",
        ): ResultActionsDsl =
            mvc.multipart("$VISITS/$visit/prescriptions") {
                file(MockMultipartFile("file", filename, "image/jpeg", content))
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
            }

        private fun MockMvcResultMatchersDsl.refused(reason: String) {
            status { isBadRequest() }
            jsonPath("$.code") { value("ORDERS_PRESCRIPTION_INVALID") }
            jsonPath("$.errors[0].field") { value("file") }
            jsonPath("$.errors[0].code") { value(reason) }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val VISITS = "/api/v1/orders/visits"

            /** The first bytes of a JPEG, then invented ones: no photo of anyone. */
            val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
            val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 5, 6, 7)
            val PDF = "%PDF-1.7\n% invented\n".toByteArray()
        }
    }
