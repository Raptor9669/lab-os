package com.labos

import com.labos.platform.NoPermissionRequired
import com.labos.platform.Requires
import com.labos.platform.SignedWebhook
import com.labos.platform.internal.web.SharedDeviceCredential
import com.labos.testkit.Verifies
import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.domain.JavaMethod
import com.tngtech.archunit.core.domain.JavaModifier
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.ArchCondition
import com.tngtech.archunit.lang.ConditionEvents
import com.tngtech.archunit.lang.SimpleConditionEvent
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.Test
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime

/** Rules from the implementation guide that need the compiled classes to check (§5.2, §5.3, §8.4). */
class ArchitectureTest {
    private val classes: JavaClasses =
        ClassFileImporter()
            .withImportOption(ImportOption.DoNotIncludeTests())
            .withImportOption { location -> !location.contains("/internal/db/jooq/") && !location.contains("/internal/web/api/") }
            .importPackages("com.labos")

    @Test
    fun `time comes from the injected clock, never from the system directly`() {
        noClasses()
            .that()
            .doNotHaveFullyQualifiedName("com.labos.platform.internal.PlatformConfiguration")
            .should()
            .callMethod(Instant::class.java, "now")
            .orShould()
            .callMethod(LocalDate::class.java, "now")
            .orShould()
            .callMethod(LocalDateTime::class.java, "now")
            .orShould()
            .callMethod(OffsetDateTime::class.java, "now")
            .orShould()
            .callMethod(ZonedDateTime::class.java, "now")
            .orShould()
            .callMethod(System::class.java, "currentTimeMillis")
            .orShould()
            .callMethod(Clock::class.java, "systemUTC")
            .orShould()
            .callMethod(Clock::class.java, "systemDefaultZone")
            .because("time must be testable and consistent: inject java.time.Clock (guide §5.3)")
            .check(classes)
    }

    @Test
    fun `the domain layer has no framework or database code`() {
        noClasses()
            .that()
            .resideInAPackage("..internal.domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("org.springframework..", "org.jooq..", "jakarta.persistence..", "java.sql..")
            .because("domain rules stay plain Kotlin, testable without Spring or a database (guide §5.2)")
            .allowEmptyShould(true)
            .check(classes)
    }

    @Test
    fun `transactions start only in use cases`() {
        methods()
            .that()
            .areAnnotatedWith(Transactional::class.java)
            .should()
            .beDeclaredInClassesThat()
            .areAnnotatedWith(Service::class.java)
            .because("use cases are the transaction boundary; @Transactional goes there and nowhere else (guide §5.2)")
            .allowEmptyShould(true)
            .check(classes)
        noClasses()
            .should()
            .beAnnotatedWith(Transactional::class.java)
            .because("mark use-case methods, not whole classes, so every transaction boundary is visible")
            .check(classes)
    }

    @Test
    @Verifies("REQ-SEC-002")
    fun `every controller method declares the permission it needs`() {
        methods()
            .that()
            .areDeclaredInClassesThat()
            .areAnnotatedWith(RestController::class.java)
            .and()
            .arePublic()
            .and(notSynthetic)
            .should(declareAPermission)
            .because("every endpoint is checked by the policy layer (guide §8.4)")
            .allowEmptyShould(true)
            .check(classes)
    }

    @Test
    fun `tests send CSRF tokens the way the staff web does`() {
        val tests = ClassFileImporter().withImportOption(ImportOption.OnlyIncludeTests()).importPackages("com.labos")

        noClasses()
            .should()
            .callMethod(SecurityMockMvcRequestPostProcessors::class.java, "csrf")
            .because(
                "spring-security-test's csrf() swaps the shared CsrfFilter's token repository for the rest of the run, " +
                    "which hides the CSRF cookie the application sends: use com.labos.test.csrfToken()",
            ).check(tests)
    }

    private val notSynthetic =
        DescribedPredicate.describe<JavaMethod>("are not synthetic") { method ->
            JavaModifier.SYNTHETIC !in method.modifiers && JavaModifier.BRIDGE !in method.modifiers
        }

    private val declareAPermission =
        object : ArchCondition<JavaMethod>(
            "be annotated with @Requires, @NoPermissionRequired, @SharedDeviceCredential or @SignedWebhook",
        ) {
            override fun check(
                method: JavaMethod,
                events: ConditionEvents,
            ) {
                val declared =
                    method.isAnnotatedWith(Requires::class.java) ||
                        method.isAnnotatedWith(NoPermissionRequired::class.java) ||
                        method.isAnnotatedWith(SharedDeviceCredential::class.java) ||
                        method.isAnnotatedWith(SignedWebhook::class.java)
                if (!declared) {
                    events.add(SimpleConditionEvent.violated(method, "${method.fullName} declares no permission"))
                }
            }
        }
}
