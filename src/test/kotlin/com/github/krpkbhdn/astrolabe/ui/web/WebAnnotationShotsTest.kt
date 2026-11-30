@file:OptIn(ExperimentalCoroutinesApi::class)

package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.graphics.Color
import com.github.krpkbhdn.astrolabe.ui.web.browser.PageScroll
import com.github.krpkbhdn.astrolabe.ui.web.browser.ShotFit
import com.github.krpkbhdn.astrolabe.web.WebItemKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/** Eager shots cropped from the shown frame, on a fake page and virtual time. */
class WebAnnotationShotsTest {
    private val fx = AnnotationFixture()
    private val view = fx.view
    private val host = fx.host
    private val shots = WebAnnotationShots(fx.service, { AnnotationFixture.SHOT_SETTINGS }, fx.scope, fx.ioContext, { fx.canShoot }, { fx.attach })

    private fun frameReady() {
        view.layout = PageViewport(800, 600)
        host.emitFrame(800, 600, Color.White)
        host.captureResult = byteArrayOf(1)
    }

    private fun rendered(id: Long = 4) = fx.answer("markBoxesRendered") { InspectorMessage.MarkBoxes(it, listOf(InspectorMessage.MarkBox(id, Rect(100.0, 100.0, 50.0, 40.0)))) }

    @Test
    fun `a shot is cropped around the mark once the page answered and a newer frame is shown`() {
        frameReady()
        val before = host.frame.value!!.version
        shots.shootMark(view, 4)
        fx.step()
        assertThat(view.annotations.shotsInFlight).isTrue()
        rendered()
        verify(fx.service).saveScreenshot(eq(4L), any())
        assertThat(host.frame.value!!.version).isGreaterThan(before)
        assertThat(host.captureCalls.single()).containsExactly(52, 52, 146, 136, ShotFit(768, 1568))
        assertThat(view.annotations.shotsInFlight).isFalse()
    }

    @Test
    fun `no file is written when no newer frame arrives in time`() {
        frameReady()
        host.paintsOnRequest = false
        shots.shootMark(view, 4)
        fx.step()
        rendered()
        fx.tick(500)
        verify(fx.service, never()).saveScreenshot(anyLong(), any())
        assertThat(host.captureCalls).isEmpty()
        assertThat(fx.errors).isEmpty()
    }

    @Test
    fun `no file is written without a frame, for a hidden page or while a user capture runs`() {
        view.layout = PageViewport(800, 600)
        shots.shootMark(view, 4)
        fx.step()
        rendered()
        frameReady()
        fx.canShoot = false
        shots.shootMark(view, 5)
        fx.step()
        rendered(5)
        fx.tick(500)
        verify(fx.service, never()).saveScreenshot(anyLong(), any())
    }

    @Test
    fun `with screenshots off nothing is asked and nothing is shot`() {
        fx.attach = false
        frameReady()
        shots.shootMark(view, 4)
        fx.step()
        assertThat(host.scripts).isEmpty()
        assertThat(view.annotations.shotsInFlight).isFalse()
    }

    @Test
    fun `shots of one browser run one after the other`() {
        frameReady()
        shots.shootMark(view, 4)
        shots.shootMark(view, 5)
        fx.step()
        assertThat(fx.queries("markBoxesRendered")).isEqualTo(1)
        rendered(4)
        assertThat(fx.queries("markBoxesRendered")).isEqualTo(2)
    }

    @Test
    fun `a selection shot is taken while its selection still stands, then the selection is cleared`() {
        frameReady()
        `when`(fx.addItemAny()).thenReturn(fx.item(9, kind = WebItemKind.SELECTION))
        var selectedWhenSaved: Boolean? = null
        `when`(fx.service.saveScreenshot(eq(9L), any())).thenAnswer { selectedWhenSaved = !view.annotations.selection.isEmpty; null }
        fx.select(1)
        view.annotations.commentText.setTextAndPlaceCursorAtEnd("note")
        fx.annotations.submitChip(view)
        fx.step()
        fx.answer("captureBoxes") { InspectorMessage.CaptureBoxes(it, listOf(InspectorMessage.BoxTarget(Rect(100.0, 100.0, 50.0, 40.0), 1))) }
        assertThat(selectedWhenSaved).isTrue()
        assertThat(view.annotations.selection.isEmpty).isTrue()
        assertThat(fx.errors).isEmpty()
    }

    @Test
    fun `a selection shot with no boxes in view writes nothing`() {
        frameReady()
        val done = fx.scope.async { shots.shootSelection(view, 9) }
        fx.step()
        fx.answer("captureBoxes") { InspectorMessage.CaptureBoxes(it, listOf(InspectorMessage.BoxTarget(Rect(0.0, 5000.0, 10.0, 10.0), 1))) }
        assertThat(done.isCompleted).isTrue()
        verify(fx.service, never()).saveScreenshot(anyLong(), any())
    }

    @Test
    fun `a user capture that starts while the frame is awaited drops the shot before and after the crop`() {
        frameReady()
        host.paintsOnRequest = false
        shots.shootMark(view, 4)
        fx.step()
        rendered()
        host.paintsOnRequest = true
        fx.canShoot = false
        fx.tick(600)
        verify(fx.service, never()).saveScreenshot(anyLong(), any())

        fx.canShoot = true
        shots.shootMark(view, 5)
        fx.step()
        host.duringCapture = { fx.canShoot = false }
        rendered(5)
        assertThat(host.captureCalls).hasSize(1)
        verify(fx.service, never()).saveScreenshot(anyLong(), any())
    }

    @Test
    fun `a page that scrolled since the answer drops the shot`() {
        frameReady()
        shots.shootMark(view, 4)
        fx.step()
        host.scroll = PageScroll(0.0, 0.0)
        host.duringFrameRequest = { host.scroll = PageScroll(0.0, 40.0) }
        rendered()
        assertThat(host.captureCalls).isEmpty()
        verify(fx.service, never()).saveScreenshot(anyLong(), any())
    }

    @Test
    fun `a mark shot first forgets the item's old screenshot`() {
        frameReady()
        shots.shootMark(view, 4)
        fx.step()
        verify(fx.service).clearScreenshot(4L)
    }

    @Test
    fun `a pending selection shot does not keep the save flag set`() {
        frameReady()
        `when`(fx.addItemAny()).thenReturn(fx.item(9, kind = WebItemKind.SELECTION))
        fx.select(1)
        fx.annotations.submitChip(view)
        fx.step()
        assertThat(view.annotations.shotsInFlight).isTrue()
        assertThat(view.annotations.saving).isFalse()
    }
}
