package com.labos.platform

/**
 * Secrets a lab gives us, such as its payment gateway's keys, sealed with the lab's own keyset
 * before they are stored (implementation guide §6.5, ADR-061). Both calls work for the current
 * tenant.
 */
interface TenantSecrets {
    /**
     * [secret], sealed for the current tenant and [context]: where it is kept, as
     * `<schema>.<table>/<row ID>`. Opening it anywhere else fails.
     */
    fun seal(
        secret: ByteArray,
        context: String,
    ): ByteArray

    /**
     * The secret [sealed] holds, opened for the current tenant and the [context] it was sealed for.
     *
     * @throws java.security.GeneralSecurityException if it was sealed for another tenant or context,
     *   or has been altered.
     */
    fun open(
        sealed: ByteArray,
        context: String,
    ): ByteArray
}
