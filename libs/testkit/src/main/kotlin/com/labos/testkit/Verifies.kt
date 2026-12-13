package com.labos.testkit

/**
 * Names the requirements a test verifies (implementation guide §13.1). Put it on a test method, or
 * on a class to cover all its tests.
 *
 * [RequirementResultsListener] records each tagged test's outcome, and the validation report joins
 * those results with the requirement registry in `docs/requirements/`. A high-risk requirement
 * without a passing test fails the build.
 */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class Verifies(
    vararg val value: String,
)
