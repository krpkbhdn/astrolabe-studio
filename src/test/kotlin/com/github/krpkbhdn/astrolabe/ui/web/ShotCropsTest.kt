package com.github.krpkbhdn.astrolabe.ui.web

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ShotCropsTest {
    private val a = CssRect(10.0, 20.0, 100.0, 50.0)
    private val b = CssRect(300.0, 200.0, 80.0, 40.0)

    @Test
    fun `regions inside the viewport shot all get a crop of the same capture`() {
        val crops = ShotCrops.plan(mapOf(1L to a, 2L to b), 800.0, 600.0, 800, 600)
        assertThat(crops.keys).containsExactly(1L, 2L)
        assertThat(crops.getValue(1).let { listOf(it.x, it.y, it.width, it.height) }).containsExactly(10, 20, 100, 50)
        assertThat(crops.getValue(2).css).isEqualTo(b)
    }

    @Test
    fun `a region the shot does not fully cover is left out`() {
        val past = CssRect(750.0, 0.0, 100.0, 50.0)
        val above = CssRect(-1.0, 0.0, 50.0, 50.0)
        assertThat(ShotCrops.plan(mapOf(1L to past, 2L to above, 3L to a), 800.0, 600.0, 800, 600).keys).containsExactly(3L)
    }

    @Test
    fun `a scaled shot maps css to pixels and the crop css matches the pixels exactly`() {
        val crop = ShotCrops.plan(mapOf(1L to CssRect(10.5, 10.0, 100.0, 50.0)), 800.0, 600.0, 400, 300).getValue(1)
        assertThat(listOf(crop.x, crop.y, crop.width, crop.height)).containsExactly(5, 5, 51, 25)
        assertThat(crop.css.x).isEqualTo(10.0)
        assertThat(crop.css.width).isEqualTo(102.0)
    }

    @Test
    fun `degenerate regions and shots give no crop`() {
        assertThat(ShotCrops.plan(mapOf(1L to CssRect(5.0, 5.0, 0.0, 10.0)), 800.0, 600.0, 800, 600)).isEmpty()
        assertThat(ShotCrops.plan(mapOf(1L to a), 0.0, 600.0, 800, 600)).isEmpty()
        assertThat(ShotCrops.plan(mapOf(1L to a), 800.0, 600.0, 0, 600)).isEmpty()
    }

    @Test
    fun `cut returns the pixels of the crop and refuses one outside the image`() {
        val image = BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB).also { it.setRGB(12, 8, 0xFF0000) }
        val png = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        val cut = ImageIO.read(ByteArrayInputStream(ShotCrops.cut(png, ShotCrop(10, 5, 10, 10, a))!!))
        assertThat(cut.width).isEqualTo(10)
        assertThat(cut.getRGB(2, 3) and 0xFFFFFF).isEqualTo(0xFF0000)
        assertThat(ShotCrops.cut(png, ShotCrop(35, 0, 10, 10, a))).isNull()
        assertThat(ShotCrops.cut(byteArrayOf(1, 2), ShotCrop(0, 0, 1, 1, a))).isNull()
    }
}
