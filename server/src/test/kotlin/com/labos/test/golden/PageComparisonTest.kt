package com.labos.test.golden

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.image.BufferedImage

class PageComparisonTest {
    @Test
    fun `the same page matches`() {
        val page = page()

        PageComparison.compare(page, copyOf(page)).shouldNotBeNull().let {
            it.pixels shouldBe 0
            it.matches shouldBe true
        }
    }

    @Test
    fun `thin anti-aliasing differences spread over the page still match`() {
        val page = page()
        val noisy = copyOf(page)
        // One changed pixel in every block, and faint changes anywhere.
        for (y in 0 until noisy.height step PageComparison.BLOCK) {
            for (x in 0 until noisy.width step PageComparison.BLOCK) {
                noisy.setRGB(
                    x,
                    y,
                    0x000000,
                )
            }
        }
        noisy.setRGB(5, 5, 0xD0D0D0)

        PageComparison.compare(page, noisy).shouldNotBeNull().matches shouldBe true
    }

    @Test
    fun `a small change dense in one place, like a misplaced vowel sign, doesn't match`() {
        val page = page()
        val changed = copyOf(page)
        changed.createGraphics().apply {
            color = Color.BLACK
            fillRect(40, 40, 4, 4)
            dispose()
        }

        val difference = PageComparison.compare(page, changed).shouldNotBeNull()

        difference.pixels shouldBe 16
        difference.blocks shouldBe 1
        difference.matches shouldBe false
        difference.marked.getRGB(41, 41) and 0xFFFFFF shouldBe 0xFF0000
    }

    @Test
    fun `pages of different sizes can't be compared`() {
        PageComparison.compare(page(), BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB)).shouldBeNull()
    }

    private fun page(): BufferedImage =
        BufferedImage(160, 120, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().apply {
                color = Color.WHITE
                fillRect(0, 0, width, height)
                dispose()
            }
        }

    private fun copyOf(image: BufferedImage): BufferedImage =
        BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().apply {
                drawImage(image, 0, 0, null)
                dispose()
            }
        }
}
