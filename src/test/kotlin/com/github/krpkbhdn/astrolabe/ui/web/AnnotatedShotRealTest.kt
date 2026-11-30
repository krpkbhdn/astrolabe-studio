package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.ui.web.browser.ShotFit
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * The eager shot, as the app takes it, in a real Chromium: the page's two-frame answer, a forced paint, then a crop of the frame that
 * follows shows the drawn mark. `ASTROLABE_REAL_JCEF=1 ./gradlew test --tests "*AnnotatedShotRealTest"`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AnnotatedShotRealTest {
    private val page = RealBrowserHarness("annotated-shot", "annotations.html")

    @BeforeAll
    fun start() = page.start()

    @AfterAll
    fun stop() = page.stop()

    private fun hasMarkRed(image: BufferedImage): Boolean =
        (0 until image.height).any { y -> (0 until image.width).any { x -> image.getRGB(x, y).let { isMarkRed(it shr 16 and 0xff, it shr 8 and 0xff, it and 0xff) } } }

    private fun isMarkRed(r: Int, g: Int, b: Int) = r > 200 && g < 90 && b < 90

    @Test
    fun `a frame cropped after the rendered answer and a forced paint shows the drawn mark`() {
        val shape = page.ask("window.__astrolabe.anchorShape('r1', {type: 'RECT', points: [{x: 100, y: 100}, {x: 220, y: 170}], width: 3})", "shapeAnchored").get("shape")
        page.evaluate(
            "(window.__astrolabe.setAnnotations([{id: '7', n: 1, status: 'open', kind: 'DRAWING', anchor: {selector: 'html', rect: {x: 0, y: 0, w: 1, h: 1}}, shapes: [$shape], targets: []}]), 1)",
        )
        val boxes = page.awaitPost("markBoxes", "window.__astrolabe.markBoxesRendered('q1', [7])")
        assertThat(boxes.get("boxes").size()).isEqualTo(1)

        val png = page.onHost { host ->
            val before = checkNotNull(host.frame.value) { "no frame" }.version
            host.requestPaint()
            runBlocking { withTimeout(RealBrowserHarness.HANG_GUARD_MILLIS) { host.frame.first { it != null && it.version > before } } }
            host.capture(52, 52, 296, 188, ShotFit(768, 1568))
        }

        assertThat(hasMarkRed(ImageIO.read(ByteArrayInputStream(checkNotNull(png) { "no crop" })))).describedAs("the mark's red stroke is in the saved crop").isTrue()
    }
}
