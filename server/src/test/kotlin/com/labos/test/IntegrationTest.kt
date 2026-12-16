package com.labos.test

import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles

/**
 * A test against the whole application and a real database. Every integration test uses the same
 * configuration, so Spring builds the context once and every test class reuses it. The server
 * listens on a random port for the few tests that need what Tomcat itself writes, such as cookie
 * attributes; the rest use MockMvc.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestDatabaseConfiguration::class, TestRendererConfiguration::class)
annotation class IntegrationTest
