package com.github.krpkbhdn.astrolabe.ui.web.browser

import org.assertj.core.api.Assertions.assertThat
import org.jetbrains.skia.Surface
import org.junit.jupiter.api.Test

class FrameCropTest {
    private fun frame(w: Int, h: Int) = Surface.makeRasterN32Premul(w, h).use { it.makeImageSnapshot() }

    @Test
    fun `size never upscales`() {
        assertThat(ShotFit.size(500, 300, 768, 1568)).isEqualTo(500 to 300)
    }

    @Test
    fun `size limits the short and the long side`() {
        assertThat(ShotFit.size(1536, 3136, 768, 1568)).isEqualTo(768 to 1568)
        assertThat(ShotFit.size(1000, 4000, 768, 1568)).isEqualTo(392 to 1568)
        assertThat(ShotFit.size(2000, 1000, 768, 1568)).isEqualTo(1536 to 768)
    }

    @Test
    fun `image is downscaled through the mipmap path`() {
        frame(2000, 1000).use { src ->
            FrameCrop.image(src, 1.0, 0, 0, 2000, 1000, ShotFit(768, 1568))!!.use {
                assertThat(it.width).isEqualTo(1536)
                assertThat(it.height).isEqualTo(768)
            }
        }
    }

    @Test
    fun `image without fit keeps its size and the crop is clamped to the frame`() {
        frame(200, 100).use { src ->
            FrameCrop.image(src, 1.0, 150, 50, 500, 500)!!.use {
                assertThat(it.width).isEqualTo(50)
                assertThat(it.height).isEqualTo(50)
            }
            assertThat(FrameCrop.image(src, 1.0, 300, 0, 10, 10)).isNull()
        }
    }

    @Test
    fun `size is untouched exactly at the limits and scaled one pixel above`() {
        assertThat(ShotFit.size(768, 1568, 768, 1568)).isEqualTo(768 to 1568)
        assertThat(ShotFit.size(1568, 768, 768, 1568)).isEqualTo(1568 to 768)
        assertThat(ShotFit.size(768, 768, 768, 1568)).isEqualTo(768 to 768)
        assertThat(ShotFit.size(769, 1568, 768, 1568)).isNotEqualTo(769 to 1568)
        assertThat(ShotFit.size(768, 1569, 768, 1568)).isNotEqualTo(768 to 1569)
        ShotFit.size(769, 1568, 768, 1568).let { assertThat(minOf(it.first, it.second)).isLessThanOrEqualTo(768) }
        ShotFit.size(5000, 5000, 768, 1568).let { assertThat(it).isEqualTo(768 to 768) }
        ShotFit.size(100, 5000, 768, 1568).let { assertThat(it.second).isEqualTo(1568) }
    }
}
