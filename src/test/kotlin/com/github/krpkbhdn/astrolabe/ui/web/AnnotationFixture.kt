@file:OptIn(ExperimentalCoroutinesApi::class)

package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.github.krpkbhdn.astrolabe.ui.web.browser.FakePageHost
import com.github.krpkbhdn.astrolabe.ui.web.browser.PageShot
import com.github.krpkbhdn.astrolabe.web.AnnotationLimits
import com.github.krpkbhdn.astrolabe.web.ElementAnchor
import com.github.krpkbhdn.astrolabe.web.WebItem
import com.github.krpkbhdn.astrolabe.web.WebItemKind
import com.github.krpkbhdn.astrolabe.web.WebItemStatus
import com.github.krpkbhdn.astrolabe.web.WebReviewService
import com.github.krpkbhdn.astrolabe.web.WebRevision
import com.github.krpkbhdn.astrolabe.web.WebShape
import com.github.krpkbhdn.astrolabe.web.WebShotSettings
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * The annotation classes over a fake page and a mocked service on a virtual-time scheduler: nothing here waits for real time or threads.
 * [step] runs what is ready now, [tick] moves virtual time.
 */
internal class AnnotationFixture(val limits: AnnotationLimits = LIMITS) {
    private val dispatcher = StandardTestDispatcher()
    val scope = TestScope(dispatcher)
    val ioContext = dispatcher
    val service: WebReviewService = mock(WebReviewService::class.java).also { `when`(it.annotationLimits()).thenReturn(limits) }
    val errors = mutableListOf<String>()
    val host = FakePageHost()
    val view = WebView(1, host).also {
        it.shown = true
        it.pageUrl = PAGE_URL
        it.pageKey = pageKeyOf(PAGE_URL)
    }
    var canShoot = true
    var attach = true
    val annotations = WebAnnotations(service, { SHOT_SETTINGS }, scope, { errors += it }, {}, { canShoot }, {}, { attach }, ioContext)
    val body = ElementTarget("body", "/html/body", "body", "", emptyList(), "", "", null, null, emptyMap(), null, null, null, null)

    fun step() = scope.runCurrent()

    fun tick(millis: Long) {
        scope.advanceTimeBy(millis)
        scope.runCurrent()
    }

    fun item(id: Long, comment: String = "", kind: WebItemKind = WebItemKind.DRAWING, shapes: List<WebShape> = emptyList(), status: WebItemStatus = WebItemStatus.OPEN) =
        WebItem(id, 1, 1, id.toInt(), mock(ElementAnchor::class.java), comment, emptyList(), status, null, null, kind, shapes, emptyList())

    /** The chip is an input on [id] with [typed] in it, the saved baseline [baseline]; updateComment answers with the written text. */
    fun open(id: Long, baseline: String, typed: String) {
        val a = view.annotations
        a.chip = ChipState.Input(id)
        a.chipBaseline = baseline
        a.chipSaved = baseline
        a.commentText.setTextAndPlaceCursorAtEnd(typed)
        `when`(service.updateComment(anyLong(), anyString())).thenAnswer { item(it.getArgument(0), it.getArgument(1)) }
    }

    fun addItemAny() = service.addItem(
        anyLong(), anyString(), anyString(), any(), anyString(), anyList(), any(), any(), anyList(), anyList(),
    )

    fun select(count: Int) = annotations.onSelection(view, InspectorMessage.Selection(List(count) { body }, count, false, Rect(10.0, 20.0, 30.0, 40.0)))

    /** Every written comment text, in call order. */
    fun writtenComments(): List<Any?> = org.mockito.Mockito.mockingDetails(service).invocations.filter { it.method.name == "updateComment" }.map { it.arguments[1] }

    fun queries(fragment: String): Int = host.scripts.count { it.contains(fragment) }

    /** Answers the newest page query whose script contains [fragment]; the reply is built from its request id. */
    fun answer(fragment: String, reply: (String) -> InspectorMessage) {
        val script = host.scripts.last { it.contains(fragment) }
        val reqId = UUID_PATTERN.find(script)!!.value
        annotations.onMarkReply(view, reqId, reply(reqId))
        step()
    }

    /** The revision's items as the service lists them (what a send checks to tell a deleted item from one on another page). */
    fun serviceHolds(vararg items: WebItem) {
        val revision = mock(WebRevision::class.java)
        `when`(revision.id()).thenReturn(REVISION_ID)
        `when`(service.findPendingRevision(1)).thenReturn(java.util.Optional.of(revision))
        `when`(service.allItems(REVISION_ID)).thenReturn(items.toList())
    }

    fun shotReady() {
        val png = ByteArrayOutputStream().also { ImageIO.write(java.awt.image.BufferedImage(100, 100, 1), "png", it) }.toByteArray()
        host.screenshotResult = PageShot(png, 100, 100, 100.0, 100.0, 1.0, false)
        view.layout = PageViewport(800, 600)
    }

    companion object {
        val LIMITS = AnnotationLimits(20, 10, 200, 512, 20.0)
        val SHOT_SETTINGS = WebShotSettings(768, 1568, 50, java.time.Duration.ofMillis(500))
        const val REVISION_ID = 5L
        const val PAGE_URL = "http://localhost/"
        private val UUID_PATTERN = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }
}
