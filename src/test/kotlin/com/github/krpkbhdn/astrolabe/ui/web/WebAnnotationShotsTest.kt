@file:OptIn(ExperimentalCoroutinesApi::class)

package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.web.WebItemKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`

/** What a send does with the changed items' screenshots, on a fake page and virtual time. */
class WebAnnotationShotsTest {
    private val fx = AnnotationFixture()
    private val view = fx.view
    private val shots = WebAnnotationShots(fx.service, { AnnotationFixture.SHOT_LIMITS }, fx.ioContext) { fx.canShoot }

    private fun box(id: Long) = { reqId: String -> InspectorMessage.MarkBoxes(reqId, listOf(InspectorMessage.MarkBox(id, Rect(10.0, 10.0, 50.0, 50.0)))) }

    private fun flushing() = fx.scope.async { shots.flush(view) }

    @Test
    fun `nothing changed means no lookup, no query and no shot`() {
        val result = flushing()
        fx.step()
        assertThat(result.getCompleted()).isEmpty()
        verifyNoInteractions(fx.service)
        assertThat(fx.host.scripts).isEmpty()
    }

    @Test
    fun `an item that is gone needs no shot and leaves no trace`() {
        fx.serviceHolds(fx.item(1))
        view.annotations.shots.mark(99)
        val result = flushing()
        fx.step()
        assertThat(result.getCompleted()).isEmpty()
        assertThat(view.annotations.shots.isEmpty()).isTrue()
        assertThat(fx.host.scripts).isEmpty()
    }

    private fun viewportShot() {
        fx.shotReady()
        val png = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(java.awt.image.BufferedImage(800, 600, 1), "png", it) }.toByteArray()
        fx.host.screenshotResult = com.github.krpkbhdn.astrolabe.ui.web.browser.PageShot(png, 800, 600, 800.0, 600.0, 1.0, false)
    }

    private fun boxes(vararg ids: Long) = { reqId: String -> InspectorMessage.MarkBoxes(reqId, ids.map { InspectorMessage.MarkBox(it, Rect(10.0 + it * 100, 10.0, 50.0, 50.0)) }) }

    @Test
    fun `several changed items share one query, one capture and one freeze`() {
        viewportShot()
        view.pageItems = listOf(fx.item(1), fx.item(2), fx.item(3))
        fx.serviceHolds(*view.pageItems.toTypedArray())
        listOf(1L, 2L, 3L).forEach(view.annotations.shots::mark)
        val result = flushing()
        fx.step()
        assertThat(fx.queries("markBoxes")).isEqualTo(1)
        assertThat(view.annotationShot).isTrue()
        assertThat(fx.host.frozen).isTrue()
        fx.answer("markBoxes", boxes(1, 2, 3))
        assertThat(result.getCompleted()).isEmpty()
        assertThat(fx.host.screenshotCalls).hasSize(1)
        listOf(1L, 2L, 3L).forEach { verify(fx.service).saveScreenshot(eq(it), any()) }
        assertThat(view.annotations.shots.isEmpty()).isTrue()
        assertThat(view.annotationShot).isFalse()
        assertThat(view.shooting).isFalse()
        assertThat(fx.host.freezes).containsExactly(true, false)
    }

    @Test
    fun `the frame is released when the capture fails`() {
        fx.shotReady()
        fx.host.screenshotResult = null
        view.pageItems = listOf(fx.item(1))
        fx.serviceHolds(view.pageItems.single())
        view.annotations.shots.mark(1)
        val result = flushing()
        fx.step()
        fx.answer("markBoxes", boxes(1))
        assertThat(result.getCompleted()).hasSize(1)
        assertThat(fx.host.freezes).containsExactly(true, false)
    }

    @Test
    fun `the frame is released when the flush times out waiting for the page`() {
        fx.shotReady()
        view.pageItems = listOf(fx.item(1))
        fx.serviceHolds(view.pageItems.single())
        view.annotations.shots.mark(1)
        val result = flushing()
        fx.step()
        assertThat(fx.host.frozen).isTrue()   // the page never answers markBoxes
        fx.tick(3_000)
        assertThat(result.getCompleted()).hasSize(1)
        assertThat(fx.host.freezes).containsExactly(true, false)
        assertThat(view.annotationShot).isFalse()
    }

    @Test
    fun `no freeze while nothing is shot`() {
        view.annotations.gesture = GestureDraft(WebTool.RECT, GesturePoint(1f, 1f))
        view.pageItems = listOf(fx.item(3))
        fx.serviceHolds(view.pageItems.single())
        view.annotations.shots.mark(3)
        val result = flushing()
        fx.tick(3_000)
        assertThat(result.getCompleted()).hasSize(1)
        assertThat(fx.host.freezes).isEmpty()
    }

    @Test
    fun `no shot is taken over a gesture in progress and the item stays pending`() {
        view.pageItems = listOf(fx.item(3))
        fx.serviceHolds(view.pageItems.single())
        view.annotations.gesture = GestureDraft(WebTool.RECT, GesturePoint(1f, 1f))
        view.annotations.shots.mark(3)
        val result = flushing()
        fx.tick(3_000)
        assertThat(result.getCompleted()).hasSize(1).allMatch { it != ShotOutcome.SAVED }
        assertThat(fx.host.scripts).isEmpty()   // no markBoxes query: nothing was photographed under the stroke
        assertThat(view.annotationShot).isFalse()
        assertThat(view.annotations.shots.take()).containsExactly(3L)
    }

    @Test
    fun `an item alive on another page is missing and stays pending`() {
        fx.serviceHolds(fx.item(7))
        view.pageItems = emptyList()   // the page shown now is not the item's
        view.annotations.shots.mark(7)
        val result = flushing()
        fx.step()
        assertThat(result.getCompleted()).containsExactly(ShotOutcome.SKIPPED)
        assertThat(view.annotations.shots.take()).containsExactly(7L)
        assertThat(fx.host.scripts).isEmpty()
    }

    @Test
    fun `an item scrolled out of view is missing and stays pending`() {
        fx.shotReady()
        view.pageItems = listOf(fx.item(4))
        fx.serviceHolds(view.pageItems.single())
        view.annotations.shots.mark(4)
        val result = flushing()
        fx.step()
        fx.answer("markBoxes") { InspectorMessage.MarkBoxes(it, emptyList()) }
        assertThat(result.getCompleted()).containsExactly(ShotOutcome.SKIPPED)
        assertThat(view.annotations.shots.take()).containsExactly(4L)
        verify(fx.service, never()).saveScreenshot(eq(4L), any())
    }

    @Test
    fun `a failed item lookup counts every changed item as alive, so nothing is lost silently`() {
        `when`(fx.service.currentRevision(1)).thenThrow(IllegalStateException("db"))
        view.annotations.shots.mark(5)
        val result = flushing()
        fx.step()
        assertThat(result.getCompleted()).hasSize(1)
        assertThat(view.annotations.shots.take()).containsExactly(5L)
    }

    @Test
    fun `an item deleted from elsewhere is dropped through cancelShots`() {
        view.annotations.shots.mark(5)
        view.annotations.shots.mark(6)
        fx.annotations.cancelShots(view, listOf(5L))
        assertThat(view.annotations.shots.take()).containsExactly(6L)
    }

    @Test
    fun `a selection shot with no boxes fails and one with nothing in view is skipped`() {
        fx.shotReady()
        val item = fx.item(9, kind = WebItemKind.SELECTION)
        val failed = fx.scope.async { shots.attach(view, item, SelectionShot(null, null)) }
        fx.step()
        assertThat(failed.getCompleted()).isEqualTo(ShotOutcome.FAILED)
        val offscreen = InspectorMessage.CaptureBoxes("r", listOf(InspectorMessage.BoxTarget(Rect(0.0, 5000.0, 10.0, 10.0), 1)))
        val skipped = fx.scope.async { shots.attach(view, item, SelectionShot(offscreen, null)) }
        fx.step()
        assertThat(skipped.getCompleted()).isEqualTo(ShotOutcome.SKIPPED)
    }
}
