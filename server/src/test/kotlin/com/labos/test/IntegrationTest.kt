package com.labos.test

import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles

/**
 * A test against the whole application and a real database. Every integration test uses the same
 * configuration, so Spring builds the context once and every test class reuses it.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@SpringBootTest
@ActiveProfiles("test")
@Import(TestDatabaseConfiguration::class)
annotation class IntegrationTest
