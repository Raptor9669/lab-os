package com.labos.platform.internal.web

/**
 * Marks a controller method that needs no staff session, because an enrolled shared PC's cookie
 * is the credential, which the use case checks (ADR-060). The contract says `shared-device`.
 * [reason] says why, for review.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
internal annotation class SharedDeviceCredential(
    val reason: String,
)
