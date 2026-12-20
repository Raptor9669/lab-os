package com.labos.consent.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.internal.app.BreachPatientMessages
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Incidents on a scene's breach register, reported, assessed and worked through the API as its staff would (ADR-034). */
@Component
internal class BreachScenes(
    private val mvc: MockMvc,
    private val scenes: ConsentScenes,
    private val dsl: DSLContext,
) {
    /** Reports an incident the lab became aware of [ago], as [staff], with [extra] fields. */
    fun report(
        staff: RequestPostProcessor,
        ago: Duration = Duration.ofHours(1),
        drill: Boolean = false,
        extra: Map<String, Any?> = emptyMap(),
    ): ResultActionsDsl =
        mvc.post(BREACHES) {
            scenes.sendJson(
                this,
                staff,
                mapOf(
                    "summary" to "A laptop was left on a train",
                    "description" to "The desk laptop was left on the 08:10 train. It was locked, and its disk is encrypted.",
                    "awareAt" to (Instant.now() - ago).truncatedTo(ChronoUnit.SECONDS).toString(),
                    "drill" to drill,
                ) + extra,
            )
        }

    /** Reports an incident as [staff] and returns its ID. */
    fun reported(
        staff: RequestPostProcessor,
        ago: Duration = Duration.ofHours(1),
        drill: Boolean = false,
    ): UUID = report(staff, ago, drill).andExpect { status { isCreated() } }.id()

    /** Assesses incident [id] as [admin], with [assessment], if [version] is still the latest. */
    fun assess(
        admin: RequestPostProcessor,
        id: UUID,
        version: Int,
        assessment: Map<String, Any?> = PERSONAL,
    ): ResultActionsDsl =
        mvc.post("$BREACHES/$id/assessments") {
            scenes.sendJson(this, admin, assessment)
            header("If-Match", "\"$version\"")
        }

    /** Reports an incident as [admin] and assesses it once, with [assessment]. */
    fun assessed(
        admin: RequestPostProcessor,
        assessment: Map<String, Any?> = PERSONAL,
        drill: Boolean = false,
    ): UUID {
        val id = reported(admin, drill = drill)
        assess(admin, id, 0, assessment).andExpect { status { isOk() } }
        return id
    }

    /** Records that [obligation] was done for incident [id] at [at], with [reference]. */
    fun notified(
        admin: RequestPostProcessor,
        id: UUID,
        obligation: String,
        at: Instant = Instant.now().truncatedTo(ChronoUnit.SECONDS),
        reference: String? = null,
    ): ResultActionsDsl =
        mvc.post("$BREACHES/$id/notifications") {
            scenes.sendJson(this, admin, mapOf("obligation" to obligation, "at" to at.toString(), "reference" to reference))
        }

    /** Adds the patients [selection] chooses to incident [id], with idempotency key [key]. */
    fun tell(
        admin: RequestPostProcessor,
        id: UUID,
        selection: Map<String, Any?>,
        key: UUID = UUID.randomUUID(),
    ): ResultActionsDsl = mvc.post("$BREACHES/$id/patient-notices") { scenes.sendJson(this, admin, selection, key) }

    /** Records that the lab told incident [id]'s unreachable patients another way, and [how]. */
    fun toldOtherwise(
        staff: RequestPostProcessor,
        id: UUID,
        how: String = "By registered post.",
    ): ResultActionsDsl = mvc.post("$BREACHES/$id/patients-told-otherwise") { scenes.sendJson(this, staff, mapOf("how" to how)) }

    fun notice(
        admin: RequestPostProcessor,
        id: UUID,
        notice: String,
        language: String? = null,
    ): ResultActionsDsl =
        mvc.get("$BREACHES/$id/notices/$notice") {
            with(admin)
            language?.let { param("language", it) }
        }

    fun close(
        admin: RequestPostProcessor,
        id: UUID,
        lessons: String = "Desk laptops stay in the lab.",
    ): ResultActionsDsl = mvc.post("$BREACHES/$id/closure") { scenes.sendJson(this, admin, mapOf("lessons" to lessons)) }

    fun get(
        admin: RequestPostProcessor,
        id: UUID,
    ): ResultActionsDsl = mvc.get("$BREACHES/$id") { with(admin) }

    /** The instances of the task that tells incident [id]'s patients. */
    fun scheduledSends(id: UUID): List<String> =
        dsl
            .select(INSTANCE)
            .from(SCHEDULED_TASKS)
            .where(TASK.eq(BreachPatientMessages.TASK_NAME), INSTANCE.contains(id.toString()))
            .fetch(INSTANCE)

    companion object {
        const val BREACHES = "/api/v1/consent/breaches"

        /** A personal data breach: who may be affected, what it could mean, and what was done. */
        val PERSONAL: Map<String, Any?> =
            mapOf(
                "personalData" to true,
                "certIn" to false,
                "kind" to "lost_device",
                "data" to listOf("identity", "contact"),
                "affectedEstimate" to 40,
                "consequences" to listOf("unwanted_contact"),
                "measures" to listOf("access_revoked"),
                "steps" to listOf("beware_calls", "keep_codes"),
                "impact" to "Patients could get unwanted calls if the disk were read.",
            )

        private val SCHEDULED_TASKS = DSL.table("framework.scheduled_tasks")
        private val TASK = DSL.field("task_name", String::class.java)
        private val INSTANCE = DSL.field("task_instance", String::class.java)
    }
}

/** The time at [path] in the response, such as `$.obligations[0].dueAt`. */
internal fun ResultActionsDsl.instant(path: String): Instant =
    OffsetDateTime.parse(JsonPath.read<String>(andReturn().response.contentAsString, path)).toInstant()

/** The string at [path] in the response. */
internal fun ResultActionsDsl.string(path: String): String = JsonPath.read(andReturn().response.contentAsString, path)
