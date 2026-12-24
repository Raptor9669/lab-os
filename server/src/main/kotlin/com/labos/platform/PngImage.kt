package com.labos.platform

import java.nio.ByteBuffer

/**
 * An image a lab uploads to print on its documents, such as its logo or the NABL symbol: a PNG, known by
 * its bytes, of at most [MAX_BYTES] and [MAX_SIDE] pixels a side, so it prints clearly and no larger file passes.
 */
object PngImage {
    const val MAX_BYTES = 256 * 1024
    const val MAX_SIDE = 2000
    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val HEADER = "IHDR".toByteArray(Charsets.US_ASCII)

    /** The error [content] earns at [field], or null for a PNG within the limits. */
    fun problem(
        field: String,
        content: ByteArray,
    ): FieldError? =
        when {
            content.isEmpty() -> FieldError(field, "Empty")
            content.size > MAX_BYTES -> FieldError(field, "Size")
            !isPng(content) -> FieldError(field, "Type")
            !fits(content) -> FieldError(field, "Size")
            else -> null
        }

    private fun isPng(content: ByteArray): Boolean =
        content.size >= WIDTH_AT + Int.SIZE_BYTES * 2 &&
            content.copyOfRange(0, SIGNATURE.size).contentEquals(SIGNATURE) &&
            content.copyOfRange(HEADER_AT, HEADER_AT + HEADER.size).contentEquals(HEADER)

    private fun fits(content: ByteArray): Boolean {
        val header = ByteBuffer.wrap(content, WIDTH_AT, Int.SIZE_BYTES * 2)
        val width = header.int
        val height = header.int
        return width in 1..MAX_SIDE && height in 1..MAX_SIDE
    }

    /** The first chunk's type follows the signature and its length; its width and height follow that. */
    private const val HEADER_AT = 12
    private const val WIDTH_AT = 16
}
