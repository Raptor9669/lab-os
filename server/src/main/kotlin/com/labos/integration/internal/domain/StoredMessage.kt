package com.labos.integration.internal.domain

import com.labos.integration.MessageChannel
import com.labos.integration.MessageId

internal enum class MessageStatus(
    val code: String,
) {
    QUEUED("queued"),
    SENT("sent"),
    FAILED("failed"),
    ;

    companion object {
        fun fromCode(code: String): MessageStatus = entries.first { it.code == code }
    }
}

/**
 * A queued message as stored. [parameters] is null once a sensitive message is sent or fails for
 * good. Its string form leaves out the recipient and the values.
 */
internal data class StoredMessage(
    val id: MessageId,
    val channel: MessageChannel,
    val recipient: String,
    val template: String,
    val language: String,
    val parameters: Map<String, String>?,
    val sensitive: Boolean,
    val status: MessageStatus,
    val attempts: Int,
) {
    override fun toString(): String = "StoredMessage(id=$id, channel=$channel, template=$template, status=$status, attempts=$attempts)"
}
