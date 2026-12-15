package com.labos.platform

/** The current lab as its own documents name it, such as its Bills of Supply (ADR-040). */
data class LabDetails(
    /** The lab's ID: the slug its staff sign in with, which its devices also enrol with (ADR-042). */
    val slug: String,
    /** The name the lab is registered under. */
    val legalName: String,
    /** The name staff and patients know it by. */
    val displayName: String,
)

/**
 * The current lab, for the modules whose documents name it. Unlike [Tenants], which is our own
 * team's, it answers only about the lab the request works for, and checks no permission of its
 * own: the use case calling it has checked its own.
 */
interface Labs {
    fun current(): LabDetails
}
