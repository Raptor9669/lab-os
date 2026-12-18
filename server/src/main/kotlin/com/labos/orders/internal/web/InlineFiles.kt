package com.labos.orders.internal.web

import com.labos.orders.internal.domain.PrescriptionType
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity

/**
 * A kept file, such as a prescription (ADR-058) or a reference lab's report (ADR-066), answered
 * as it was kept, with its own type and never cached. An image may be shown and nothing more: its
 * policy sandboxes it. A PDF opens in the browser's own viewer, which a sandbox would refuse.
 */
internal object InlineFiles {
    private const val CONTENT_TYPE_OPTIONS = "X-Content-Type-Options"
    private const val NOSNIFF = "nosniff"
    private const val CONTENT_SECURITY_POLICY = "Content-Security-Policy"
    private const val IMAGE_POLICY = "sandbox; default-src 'none'; img-src 'self'; style-src 'unsafe-inline'"

    fun of(
        type: PrescriptionType,
        name: String,
        content: ByteArray,
    ): ResponseEntity<Resource> {
        val response =
            ResponseEntity
                .ok()
                .contentType(MediaType.parseMediaType(type.mediaType))
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename("$name.${type.extension}").build().toString())
                .header(CONTENT_TYPE_OPTIONS, NOSNIFF)
        if (type != PrescriptionType.PDF) response.header(CONTENT_SECURITY_POLICY, IMAGE_POLICY)
        return response.body(ByteArrayResource(content))
    }
}
