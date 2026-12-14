package com.labos.test.golden

import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.jupiter.api.Assertions.fail
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** A rendered PDF as golden tests compare it: each page's text and image. */
class RenderedPdf private constructor(
    /** Each page's text, one trimmed line per line of text, without blank lines. */
    val pageTexts: List<String>,
    val pageImages: List<BufferedImage>,
) {
    /** Every page's text, each page after a `--- page N ---` line, as baselines keep it. */
    val text: String
        get() = pageTexts.withIndex().joinToString("") { (index, text) -> "--- page ${index + 1} ---\n$text\n" }

    companion object {
        /** Low enough to keep baselines small, high enough to show a misplaced vowel sign. */
        private const val DPI = 96f
        private val SPACES = Regex("\\s+")

        fun of(pdf: ByteArray): RenderedPdf =
            Loader.loadPDF(pdf).use { document ->
                val renderer = PDFRenderer(document)
                RenderedPdf(
                    pageTexts = (1..document.numberOfPages).map { textOf(document, it) },
                    pageImages = (0 until document.numberOfPages).map { renderer.renderImageWithDPI(it, DPI, ImageType.RGB) },
                )
            }

        private fun textOf(
            document: PDDocument,
            page: Int,
        ): String {
            val stripper =
                PDFTextStripper().apply {
                    startPage = page
                    endPage = page
                }
            return stripper
                .getText(document)
                .lines()
                .map { it.trim().replace(SPACES, " ") }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
        }
    }
}

/**
 * Compares rendered reports with the baselines a person approved, as text and as page images
 * (implementation guide §10.3; the tolerance is [PageComparison]'s). A baseline is
 * src/test/resources/reports/golden/<name>/: text.txt, and page-N.png for each page.
 *
 * On a difference the test fails and leaves the new pages, with images marking what changed, in
 * build/golden/<name>/. Run with -Plabos.golden.approve, the tests write the new pages as the
 * baselines instead, for a person to look at before committing them; CI never approves.
 */
object GoldenPdf {
    private val baselines = directory("labos.golden.baselines")
    private val review = directory("labos.golden.output")
    private val approving = System.getProperty("labos.golden.approve").toBoolean()
    private val PAGE = Regex("page-\\d+\\.png")

    /** A page, or in build/golden/ the image marking what changed on it. */
    private val PAGE_OR_MARKED = Regex("page-\\d+(-diff)?\\.png")

    /** How [pdf] differs from [name]'s approved baseline, without writing anything. */
    fun differencesFrom(
        name: String,
        pdf: ByteArray,
    ): List<String> = differences(RenderedPdf.of(pdf), baselines.resolve(name)).map { it.description }

    fun assertMatchesBaseline(
        name: String,
        pdf: ByteArray,
    ) {
        val actual = RenderedPdf.of(pdf)
        val baseline = baselines.resolve(name)
        if (approving) {
            check(System.getenv("CI") == null) { "A person approves golden baselines, never CI" }
            write(actual, baseline)
            return
        }
        val differences = differences(actual, baseline)
        if (differences.isEmpty()) return
        val output = review.resolve(name)
        write(actual, output)
        differences.forEach { difference ->
            difference.marked?.let { ImageIO.write(it, "png", output.resolve("page-${difference.page}-diff.png").toFile()) }
        }
        fail<Unit>(
            "$name differs from its approved baseline:\n" +
                differences.joinToString("\n") { "  ${it.description}" } +
                "\nThe new pages are in $output. If they are right, rerun with -Plabos.golden.approve and review the baselines.",
        )
    }

    private class Difference(
        val description: String,
        val page: Int? = null,
        val marked: BufferedImage? = null,
    )

    private fun differences(
        actual: RenderedPdf,
        baseline: Path,
    ): List<Difference> {
        val text = baseline.resolve("text.txt")
        if (!text.exists()) return listOf(Difference("no approved baseline in $baseline"))
        return buildList {
            textDifference(text.readText().lines(), actual.text.lines())?.let(::add)
            val expectedPages = pagesIn(baseline)
            if (expectedPages != actual.pageImages.size) add(Difference("expected $expectedPages pages, got ${actual.pageImages.size}"))
            actual.pageImages.take(expectedPages).forEachIndexed { index, image ->
                pageDifference(index + 1, ImageIO.read(baseline.resolve("page-${index + 1}.png").toFile()), image)?.let(::add)
            }
        }
    }

    private fun textDifference(
        expected: List<String>,
        actual: List<String>,
    ): Difference? {
        val line = (0 until maxOf(expected.size, actual.size)).firstOrNull { expected.getOrNull(it) != actual.getOrNull(it) }
        return line?.let {
            Difference("text line ${it + 1}: expected ${quoted(expected.getOrNull(it))}, got ${quoted(actual.getOrNull(it))}")
        }
    }

    private fun quoted(line: String?): String = line?.let { "“$it”" } ?: "nothing"

    private fun pageDifference(
        page: Int,
        expected: BufferedImage,
        actual: BufferedImage,
    ): Difference? {
        val difference =
            PageComparison.compare(expected, actual)
                ?: return Difference(
                    "page $page: expected ${expected.width}×${expected.height} pixels, got ${actual.width}×${actual.height}",
                )
        if (difference.matches) return null
        return Difference("page $page: ${difference.pixels} pixels differ, dense in ${difference.blocks} places", page, difference.marked)
    }

    private fun pagesIn(directory: Path): Int =
        Files.list(directory).use { files ->
            files.filter { it.fileName.toString().matches(PAGE) }.count()
        }.toInt()

    private fun write(
        rendered: RenderedPdf,
        directory: Path,
    ) {
        directory.createDirectories()
        Files.list(directory).use { files -> files.filter { it.fileName.toString().matches(PAGE_OR_MARKED) }.forEach(Files::delete) }
        directory.resolve("text.txt").writeText(rendered.text)
        rendered.pageImages.forEachIndexed {
            index,
            image,
            ->
            ImageIO.write(image, "png", directory.resolve("page-${index + 1}.png").toFile())
        }
    }

    private fun directory(property: String): Path = Path.of(System.getProperty(property) ?: error("Run the tests through Gradle"))
}
