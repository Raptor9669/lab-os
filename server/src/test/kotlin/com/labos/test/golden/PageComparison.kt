package com.labos.test.golden

import java.awt.image.BufferedImage
import kotlin.math.abs

/** How a page image differs from its baseline. */
class PageDifference(
    /** Pixels whose colour moved more than the channel tolerance. */
    val pixels: Int,
    /** Blocks holding more differing pixels than anti-aliasing explains. */
    val blocks: Int,
    /** The page faded, with every differing pixel in red, for a person to look at. */
    val marked: BufferedImage,
) {
    val matches: Boolean get() = blocks == 0
}

/**
 * Compares a page image with its baseline. Rendering the same report twice gives the same pixels,
 * but anti-aliasing can vary a little between machines: thin, scattered differences. A real change,
 * such as a misplaced vowel sign or a broken conjunct, is dense in one place. So the page is cut
 * into blocks of [BLOCK]×[BLOCK] pixels, and it matches when no block holds more than
 * [BLOCK_TOLERANCE] differing pixels.
 */
object PageComparison {
    /** A pixel differs when a colour channel moves more than this, out of 255. */
    const val CHANNEL_TOLERANCE = 64

    /** About one line of 10 pt text high, at the 96 dpi pages are rendered at. */
    const val BLOCK = 16

    const val BLOCK_TOLERANCE = 8

    private const val WHITE = 0xFFFFFF
    private const val FADED = 0xE0E0E0
    private const val MARKED = 0xFF0000

    /** Null when the pages aren't the same size, so can't be compared pixel by pixel. */
    fun compare(
        expected: BufferedImage,
        actual: BufferedImage,
    ): PageDifference? {
        if (expected.width != actual.width || expected.height != actual.height) return null
        val marked = BufferedImage(actual.width, actual.height, BufferedImage.TYPE_INT_RGB)
        val perBlock = HashMap<Long, Int>()
        for (y in 0 until actual.height) {
            for (x in 0 until actual.width) {
                val colour = actual.getRGB(x, y) and WHITE
                if (distance(expected.getRGB(x, y), colour) > CHANNEL_TOLERANCE) {
                    perBlock.merge(blockOf(x, y), 1, Int::plus)
                    marked.setRGB(x, y, MARKED)
                } else {
                    marked.setRGB(x, y, if (colour == WHITE) WHITE else FADED)
                }
            }
        }
        return PageDifference(perBlock.values.sum(), perBlock.values.count { it > BLOCK_TOLERANCE }, marked)
    }

    private fun blockOf(
        x: Int,
        y: Int,
    ): Long = (y / BLOCK).toLong() shl Int.SIZE_BITS or (x / BLOCK).toLong()

    private fun distance(
        a: Int,
        b: Int,
    ): Int = (0..2).maxOf { channel -> abs((a shr (channel * Byte.SIZE_BITS) and 0xFF) - (b shr (channel * Byte.SIZE_BITS) and 0xFF)) }
}
