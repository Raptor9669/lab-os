package com.labos.platform

import io.nayuki.qrcodegen.QrCode
import java.util.Base64

/** QR codes, for patient links (ADR-031) and later report verification (implementation guide §10.6). */
object QrCodes {
    /** The light margin round the code, in modules: four is the standard's minimum. */
    private const val QUIET_ZONE = 4

    /**
     * [text] as a QR code in SVG, black on white, with medium error correction, which survives a
     * scratched or glaring screen. One path draws every dark module, so the image stays small.
     */
    fun svg(text: String): String {
        val code = QrCode.encodeText(text, QrCode.Ecc.MEDIUM)
        val size = code.size + 2 * QUIET_ZONE
        val modules =
            buildString {
                for (y in 0 until code.size) {
                    for (x in 0 until code.size) {
                        if (code.getModule(x, y)) append("M${x + QUIET_ZONE},${y + QUIET_ZONE}h1v1h-1z")
                    }
                }
            }
        return """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 $size $size" shape-rendering="crispEdges">""" +
            """<rect width="100%" height="100%" fill="#ffffff"/><path d="$modules" fill="#000000"/></svg>"""
    }

    /** [text]'s QR code as a data URI, for a page that carries its images itself. */
    fun svgDataUri(text: String): String = "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(svg(text).toByteArray())
}
