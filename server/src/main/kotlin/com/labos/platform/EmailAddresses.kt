package com.labos.platform

/**
 * The email addresses Lab OS keeps and sends to: one mailbox at a domain, at most 254 characters,
 * without the quoted local parts and address literals RFC 5321 allows, which no patient's address
 * needs and some providers refuse. The databases check the same form.
 */
object EmailAddresses {
    const val MAX_LENGTH = 254
    private const val ATOM = "[A-Za-z0-9!#\$%&'*+/=?^_`{|}~-]+"
    private const val LABEL = "[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?"
    private val FORMAT = Regex("^$ATOM(\\.$ATOM)*@$LABEL(\\.$LABEL)+$")

    fun isValid(address: String): Boolean = address.length <= MAX_LENGTH && FORMAT.matches(address)

    /** The address in [entered], trimmed, its domain in lower case, which it ignores; null if it isn't one. */
    fun parse(entered: String): String? {
        val trimmed = entered.trim()
        if (!isValid(trimmed)) return null
        val at = trimmed.lastIndexOf('@')
        return trimmed.substring(0, at) + trimmed.substring(at).lowercase()
    }

    /** [address] as a person might show it in part: its first letter and its domain, such as r•••@example.com. */
    fun masked(address: String): String = address.first() + "•••" + address.substring(address.lastIndexOf('@'))
}
