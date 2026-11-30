package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.github.krpkbhdn.astrolabe.ui.web.browser.FakePageHost
import com.github.krpkbhdn.astrolabe.web.ElementAnchor
import com.github.krpkbhdn.astrolabe.web.WebItem
import com.github.krpkbhdn.astrolabe.web.WebItemKind
import com.github.krpkbhdn.astrolabe.web.WebItemStatus
import com.github.krpkbhdn.astrolabe.web.WebReviewService
import com.github.krpkbhdn.astrolabe.web.WebShape
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`

/** The comment auto-save and the no-notice rule of background shots, driven through the real [WebAnnotations] over a fake page. */
class WebAnnotationsCommitTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val service = mock(WebReviewService::class.java)
    private val errors = CopyOnWriteArrayList<String>()
    private val host = FakePageHost()
    private val view = WebView(1, host)
    init { view.shown = true }
    private var limits: () -> com.github.krpkbhdn.astrolabe.ui.web.browser.ShotLimits = { error("no shot expected") }
    private val annotations = WebAnnotations(service, { limits() }, { 20 }, scope, { errors += it }, {}, { true }, {})

    private fun item(id: Long, comment: String = "", kind: WebItemKind = WebItemKind.DRAWING) =
        WebItem(id, 1, 1, id.toInt(), mock(ElementAnchor::class.java), comment, emptyList(), WebItemStatus.OPEN, null, null, kind, emptyList(), emptyList())

    private fun open(id: Long, baseline: String, typed: String) {
        val a = view.annotations
        a.chip = ChipState.Input(id)
        a.chipBaseline = baseline
        a.chipSaved = baseline
        a.commentText.setTextAndPlaceCursorAtEnd(typed)
        `when`(service.updateComment(anyLong(), anyString())).thenAnswer { item(it.getArgument(0), it.getArgument(1)) }
    }

    @AfterEach
    fun stop() = scope.cancel()

    @Test
    fun `a gesture, tool switch, page change or Enter commits the typed text to its own item`() {
        listOf<() -> Unit>(
            { annotations.selectTool(view, WebTool.RECT) },
            { annotations.pageChanged(view) },
            { annotations.submitChip(view) },
            { annotations.endChip(view) },
        ).forEachIndexed { i, action ->
            open(10L + i, "", "text$i")
            action()
            verify(service, timeout(2_000)).updateComment(10L + i, "text$i")
            assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
        }
        assertThat(errors).isEmpty()
    }

    @Test
    fun `autosave writes once, an unchanged text is not written again`() {
        open(5, "", "typed")
        annotations.autoSaveChip(view)
        annotations.endChip(view)
        verify(service, timeout(2_000)).updateComment(5, "typed")
        Thread.sleep(300)
        verify(service, org.mockito.Mockito.times(1)).updateComment(anyLong(), anyString())
    }

    @Test
    fun `Escape after an autosave writes the baseline back, in order`() {
        open(5, "before", "before and more")
        annotations.autoSaveChip(view)
        annotations.escapeChip(view)
        verify(service, timeout(2_000).times(2)).updateComment(anyLong(), anyString())
        val written = org.mockito.Mockito.mockingDetails(service).invocations.filter { it.method.name == "updateComment" }.map { it.arguments[1] }
        assertThat(written).containsExactly("before and more", "before")
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
    }

    @Test
    fun `Escape without an autosave writes nothing`() {
        open(5, "before", "before and more")
        annotations.escapeChip(view)
        Thread.sleep(300)
        verify(service, never()).updateComment(anyLong(), anyString())
    }

    @Test
    fun `a flush with nothing pending, or only shots of vanished items, raises no notice and takes no shot`() = runBlocking {
        view.annotations.shots.mark(99)
        annotations.flush(view)
        assertThat(errors).isEmpty()
        assertThat(host.scripts).isEmpty()
        verifyNoInteractions(service)
    }

    @Test
    fun `a flush never shoots over a gesture in progress and reports the missing shot once`() = runBlocking {
        view.pageItems = listOf(item(3))
        view.annotations.gesture = GestureDraft(WebTool.RECT, GesturePoint(1f, 1f))
        view.annotations.shots.mark(3)
        annotations.flush(view)
        assertThat(errors).containsExactly(ShotOutcome.MISSING_NOTICE)
        assertThat(host.scripts).isEmpty()   // no markBoxes query: nothing was photographed under the stroke
        assertThat(view.shooting).isFalse()
        assertThat(view.annotationShot).isFalse()
        assertThat(view.annotations.shots.take()).containsExactly(3L)   // not lost: the next send tries again
    }

    @Test
    fun `a flush with several changed items shoots each exactly once and one at a time`() = runBlocking {
        val png = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(java.awt.image.BufferedImage(100, 100, 1), "png", it) }.toByteArray()
        host.screenshotResult = com.github.krpkbhdn.astrolabe.ui.web.browser.PageShot(png, 100, 100, 100.0, 100.0, 1.0, false)
        view.layout = PageViewport(400, 300)
        limits = { com.github.krpkbhdn.astrolabe.ui.web.browser.ShotLimits(32_767, 64_000_000, 52_428_800) }
        view.pageItems = listOf(item(1), item(2), item(3))
        listOf(1L, 2L, 3L).forEach(view.annotations.shots::mark)
        val seen = CopyOnWriteArrayList<Long>()
        val openCount = java.util.concurrent.atomic.AtomicInteger()
        val maxOpen = java.util.concurrent.atomic.AtomicInteger()
        val answered = java.util.concurrent.atomic.AtomicInteger()
        val responder = Thread {
            while (!Thread.currentThread().isInterrupted) {
                val list = host.scripts.toList()
                if (list.size > answered.get()) {
                    val js = list[answered.getAndIncrement()]
                    if (js.contains("markBoxes")) {
                        maxOpen.accumulateAndGet(openCount.incrementAndGet(), ::maxOf)
                        val req = Regex("\"([0-9a-f-]{36})\"").find(js)!!.groupValues[1]
                        val id = Regex("""\[(\d+)\]""").find(js)!!.groupValues[1].toLong()
                        seen += id
                        Thread.sleep(30)
                        openCount.decrementAndGet()
                        annotations.onMarkReply(view, req, InspectorMessage.MarkBoxes(req, listOf(InspectorMessage.MarkBox(id, Rect(10.0, 10.0, 50.0, 50.0)))))
                    }
                } else Thread.sleep(5)
            }
        }.also { it.isDaemon = true; it.start() }
        try {
            annotations.flush(view)
        } finally {
            responder.interrupt()
        }
        assertThat(seen).containsExactlyInAnyOrder(1L, 2L, 3L)
        assertThat(maxOpen.get()).isEqualTo(1)
        assertThat(errors).isEmpty()
        assertThat(host.screenshotCalls).hasSize(3)
        listOf(1L, 2L, 3L).forEach { verify(service, org.mockito.Mockito.times(1)).saveScreenshot(org.mockito.ArgumentMatchers.eq(it), org.mockito.ArgumentMatchers.any()) }
        assertThat(view.annotations.shots.take()).isEmpty()
        assertThat(errors).isEmpty()
    }

    @Test
    fun `a flush with no changed item takes no shot and asks the page nothing`() = runBlocking {
        view.pageItems = listOf(item(3))
        annotations.flush(view)
        assertThat(errors).isEmpty()
        assertThat(host.scripts).isEmpty()
    }

    @Test
    fun `a new mark first commits the previous mark's pending text to its own item, before it asks the page about crossings`() {
        open(5, "", "note for five")
        view.pageItems = listOf(item(3))   // an open drawing to cross: only then is the page asked
        val target = ElementTarget("body", "/html/body", "body", "", emptyList(), "", "", null, null, emptyMap(), null, null, null, null)
        val points = listOf(GesturePoint(1f, 1f), GesturePoint(9f, 9f))
        view.annotations.drawing = PendingDrawing().requested("r1", AnchorRequest(WebShape.Type.RECT, points, 3.0))
        annotations.onAnchored(view, InspectorMessage.ShapeAnchored("r1", ShapeTarget("rect", emptyList(), emptyList(), 3.0, target, emptyList())))
        val deadline = System.currentTimeMillis() + 2_000
        while (host.scripts.none { it.contains("intersectingMarks") } && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertThat(host.scripts).anyMatch { it.contains("intersectingMarks") }
        verify(service).updateComment(5, "note for five")   // already written when the crossing query goes out
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
    }

    private val body = ElementTarget("body", "/html/body", "body", "", emptyList(), "", "", null, null, emptyMap(), null, null, null, null)

    private fun anchoredWith(hits: List<Long>?, pendingBefore: Boolean = false) {
        val points = listOf(GesturePoint(1f, 1f), GesturePoint(9f, 9f))
        var drawing = PendingDrawing().requested("r1", AnchorRequest(WebShape.Type.RECT, points, 3.0))
        if (pendingBefore) drawing = drawing.requested("r0", AnchorRequest(WebShape.Type.RECT, points, 3.0)).anchored("r0")
        view.annotations.drawing = drawing
        view.pageItems = listOf(item(3))
        `when`(service.addItem(anyLong(), anyString(), anyString(), org.mockito.ArgumentMatchers.any(), anyString(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyList())).thenReturn(item(8))
        annotations.onAnchored(view, InspectorMessage.ShapeAnchored("r1", ShapeTarget("rect", emptyList(), emptyList(), 3.0, body, emptyList()), hits))
    }

    @Test
    fun `crossings the page sent with the anchor are used without a second query`() {
        anchoredWith(emptyList())
        val deadline = System.currentTimeMillis() + 2_000
        while (view.annotations.chip == ChipState.Hidden && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertThat(view.annotations.chip).isInstanceOf(ChipState.Hint::class.java)
        assertThat(host.scripts).noneMatch { it.contains("intersectingMarks") }
        assertThat(view.annotations.chipBox).describedAs("the chip's first target is the drawn stroke").isNotNull()
    }

    @Test
    fun `with an earlier mark still being saved the crossings are asked again`() {
        anchoredWith(emptyList(), pendingBefore = true)
        val deadline = System.currentTimeMillis() + 2_000
        while (host.scripts.none { it.contains("intersectingMarks") } && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertThat(host.scripts).anyMatch { it.contains("intersectingMarks") }
    }

    @Test
    fun `a new mark on a page without an open drawing does not ask the page about crossings`() {
        view.annotations.drawing = PendingDrawing().requested("r1", AnchorRequest(WebShape.Type.RECT, listOf(GesturePoint(1f, 1f), GesturePoint(9f, 9f)), 3.0))
        val target = ElementTarget("body", "/html/body", "body", "", emptyList(), "", "", null, null, emptyMap(), null, null, null, null)
        annotations.onAnchored(view, InspectorMessage.ShapeAnchored("r1", ShapeTarget("rect", emptyList(), emptyList(), 3.0, target, emptyList())))
        Thread.sleep(500)
        assertThat(host.scripts).noneMatch { it.contains("intersectingMarks") }
    }


    @Test
    fun `a freshly placed mark is the selection at once, the page outlines it and Delete removes it without asking`() {
        view.annotations.selection = SelectionInfo(listOf(body), 1, false, Rect(0.0, 0.0, 5.0, 5.0))
        anchoredWith(emptyList())
        val deadline = System.currentTimeMillis() + 2_000
        while (view.annotations.marks.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertThat(view.annotations.marks).containsExactly(8L)
        assertThat(view.annotations.selection.isEmpty).describedAs("an element selection is dropped").isTrue()
        assertThat(host.scripts).anyMatch { it.contains("setSelectedMarks([8])") }
        assertThat(view.hotKeyModes().marksSelected).isTrue()
        assertThat(WebHotKeys.resolve(java.awt.event.KeyEvent.VK_DELETE, 0, view.hotKeyModes(), false)).isEqualTo(WebAction.DeleteMarks)
        assertThat(WebHotKeys.resolve(java.awt.event.KeyEvent.VK_BACK_SPACE, 0, view.hotKeyModes(), false)).isEqualTo(WebAction.DeleteMarks)
        while (view.annotations.chip == ChipState.Hidden && System.currentTimeMillis() < deadline) Thread.sleep(10)
        annotations.deleteMarks(view)
        verify(service, timeout(2_000)).deleteItem(1, 8)
        assertThat(view.annotations.marks).isEmpty()
        assertThat(view.annotations.chip).describedAs("the hint goes with its mark").isEqualTo(ChipState.Hidden)
    }

    @Test
    fun `a page selection opens the feedback popover next to its box at once, keeps the text across a changed selection and loses it with the selection`() {
        annotations.onSelection(view, InspectorMessage.Selection(listOf(body), 1, false, Rect(10.0, 20.0, 30.0, 40.0)))
        assertThat(view.annotations.chip).isEqualTo(ChipState.Input(null))
        assertThat(view.annotations.chipBox).isEqualTo(Rect(10.0, 20.0, 30.0, 40.0))
        view.annotations.commentText.setTextAndPlaceCursorAtEnd("typed")
        annotations.onSelection(view, InspectorMessage.Selection(listOf(body, body), 2, false, Rect(0.0, 0.0, 50.0, 50.0)))
        assertThat(view.annotations.chip).isEqualTo(ChipState.Input(null))
        assertThat(view.annotations.commentText.text.toString()).isEqualTo("typed")
        annotations.onSelection(view, InspectorMessage.Selection(emptyList(), 0, false, null))
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
        assertThat(view.annotations.commentText.text.toString()).isEmpty()
    }

    @Test
    fun `Escape in the selection popover discards the text and clears the selection, saving nothing`() {
        annotations.onSelection(view, InspectorMessage.Selection(listOf(body), 1, false, Rect(10.0, 20.0, 30.0, 40.0)))
        view.annotations.commentText.setTextAndPlaceCursorAtEnd("typed")
        assertThat(escapeStep(view.annotations.escapeState(false, false, false))).isEqualTo(EscapeStep.POPOVER)
        annotations.escapeChip(view)
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
        assertThat(view.annotations.selection.isEmpty).isTrue()
        assertThat(host.scripts).anyMatch { it.contains("clearSelection") }
        verify(service, never()).addItem(anyLong(), anyString(), anyString(), org.mockito.ArgumentMatchers.any(), anyString(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyList())
    }

    @Test
    fun `Save in the selection popover creates one SELECTION item with the typed text, even blank, and closes the popover`() {
        `when`(service.addItem(anyLong(), anyString(), anyString(), org.mockito.ArgumentMatchers.any(), anyString(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyList()))
            .thenReturn(item(9, kind = WebItemKind.SELECTION))
        annotations.onSelection(view, InspectorMessage.Selection(listOf(body), 1, false, Rect(10.0, 20.0, 30.0, 40.0)))
        annotations.submitChip(view)
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
        verify(service, timeout(2_000)).addItem(
            org.mockito.ArgumentMatchers.eq(1L), anyString(), anyString(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(""), org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(WebItemKind.SELECTION), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyList(),
        )
    }

    @Test
    fun `a selection message during a marquee drag shows no popover yet`() {
        view.annotations.gesture = GestureDraft(WebTool.SELECT, GesturePoint(0f, 0f))
        annotations.onSelection(view, InspectorMessage.Selection(listOf(body), 1, false, Rect(10.0, 20.0, 30.0, 40.0)))
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
    }
    private fun addItemAny() = service.addItem(
        anyLong(), anyString(), anyString(), org.mockito.ArgumentMatchers.any(), anyString(), org.mockito.ArgumentMatchers.anyList(),
        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyList(),
    )

    private fun select(count: Int) = annotations.onSelection(
        view, InspectorMessage.Selection(List(count) { body }, count, false, Rect(10.0, 20.0, 30.0, 40.0)),
    )

    @Test
    fun `an extended selection keeps the card open and the typed text and updates the count`() {
        select(1)
        view.annotations.commentText.setTextAndPlaceCursorAtEnd("typed")
        select(3)
        assertThat(view.annotations.chip).isEqualTo(ChipState.Input(null))
        assertThat(view.annotations.commentText.text.toString()).isEqualTo("typed")
        assertThat(view.annotations.selection.count).isEqualTo(3)
    }

    @Test
    fun `a selection never shows the auto-save hint chip`() {
        select(2)
        assertThat(view.annotations.chip).isNotInstanceOf(ChipState.Hint::class.java)
    }

    @Test
    fun `switching to a drawing tool saves non-blank selection text as one SELECTION item`() {
        `when`(addItemAny()).thenReturn(item(9, kind = WebItemKind.SELECTION))
        select(1)
        view.annotations.commentText.setTextAndPlaceCursorAtEnd("note")
        annotations.selectTool(view, WebTool.RECT)
        verify(service, timeout(2_000)).addItem(
            org.mockito.ArgumentMatchers.eq(1L), anyString(), anyString(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("note"), org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(WebItemKind.SELECTION), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyList(),
        )
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
    }

    @Test
    fun `switching to a drawing tool with blank selection text saves nothing and the palette Comment button reopens the card`() {
        select(2)
        annotations.selectTool(view, WebTool.RECT)
        Thread.sleep(300)
        verify(service, never()).addItem(
            anyLong(), anyString(), anyString(), org.mockito.ArgumentMatchers.any(), anyString(), org.mockito.ArgumentMatchers.anyList(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyList(),
        )
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
        assertThat(view.annotations.selection.count).describedAs("selection survives").isEqualTo(2)
        annotations.openSelectionComment(view)
        assertThat(view.annotations.chip).isEqualTo(ChipState.Input(null))
        assertThat(view.annotations.commentText.text.toString()).isEmpty()
    }

    @Test
    fun `reopening the card with no selection does nothing`() {
        annotations.openSelectionComment(view)
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
    }

    @Test
    fun `a pen drag of 20000 moves with a preview each stays linear`() {
        val bounds = GestureRect(0f, 0f, 100_000f, 1_000f)
        var draft = GestureDraft(WebTool.PEN, GesturePoint(0f, 0f), stroke = StrokeDraft(GesturePoint(0f, 0f)))
        val start = System.nanoTime()
        for (x in 1..20_000) {
            draft = draft.moved(GesturePoint(x * 3f, (x % 7).toFloat()), false)
            assertThat(draft.preview(bounds).size).isEqualTo(x + 1)   // O(1) view; a copy or simplify per move would be quadratic
        }
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(5_000)
    }

    @Test
    fun `Escape in the hint keeps the mark selected, the next Escape step clears the selection`() {
        val a = view.annotations
        a.marks = setOf(8L)
        a.chip = ChipLifecycle.marked(8)
        assertThat(escapeStep(a.escapeState(false, false, false))).describedAs("hint is the nearest thing").isEqualTo(EscapeStep.POPOVER)
        annotations.escapeChip(view)
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        assertThat(a.marks).describedAs("mark stays selected after the first Esc").containsExactly(8L)
        assertThat(escapeStep(a.escapeState(false, false, false))).describedAs("second Esc clears the selection").isEqualTo(EscapeStep.SELECTION)
    }

    @Test
    fun `Delete removes only open items of this page, whatever the selection holds`() {
        view.pageItems = listOf(item(8), item(9, kind = WebItemKind.SELECTION))
        view.annotations.marks = setOf(8L, 9L, 77L)
        annotations.deleteMarks(view)
        verify(service, timeout(2_000)).deleteItem(1, 8)
        verify(service, timeout(2_000)).deleteItem(1, 9)
        verify(service, never()).deleteItem(1, 77)
    }

    @Test
    fun `a new document at the same address drops the selected marks`() {
        view.annotations.marks = setOf(8L)
        view.annotations.chip = ChipLifecycle.marked(8)
        annotations.documentChanged(view)
        assertThat(view.annotations.marks).isEmpty()
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
    }

    @Test
    fun `a comment write queued for a deleted mark is skipped without an error`() {
        open(8, "", "typed")
        view.pageItems = listOf(item(8))
        view.annotations.marks = setOf(8L)
        view.annotations.deletedMarks += 8L
        annotations.autoSaveChip(view)
        Thread.sleep(300)
        verify(service, never()).updateComment(anyLong(), anyString())
        assertThat(errors).isEmpty()
    }

    @Test
    fun `deleting a mark whose input is open discards the typed text and writes nothing`() {
        open(8, "", "typed")
        view.pageItems = listOf(item(8))
        view.annotations.marks = setOf(8L)
        annotations.deleteMarks(view)
        verify(service, timeout(2_000)).deleteItem(1, 8)
        Thread.sleep(200)
        verify(service, never()).updateComment(anyLong(), anyString())
        assertThat(view.annotations.chip).isEqualTo(ChipState.Hidden)
        assertThat(view.annotations.commentText.text.toString()).isEmpty()
    }

    @Test
    fun `an existing mark's hint ignores typing and Q opens the input prefilled at the end, Enter and Esc then behave as for a fresh mark`() {
        val a = view.annotations
        view.pageItems = listOf(item(8, "old"))
        a.marks = setOf(8L)
        a.chip = ChipLifecycle.marked(8, fresh = false)
        annotations.chipTyped(view, "x")
        assertThat(a.chip).describedAs("typing arms nothing").isEqualTo(ChipState.Hint(8, fresh = false))
        assertThat(a.commentOpen).isFalse()
        `when`(service.updateComment(anyLong(), anyString())).thenAnswer { item(it.getArgument(0), it.getArgument(1)) }
        annotations.editMarkComment(view, annotations.selectedItem(view)!!)
        assertThat(a.chip).isEqualTo(ChipState.Input(8))
        assertThat(a.commentText.text.toString()).isEqualTo("old")
        assertThat(a.commentText.selection.start).isEqualTo(3)
        a.commentText.setTextAndPlaceCursorAtEnd("old more")
        annotations.submitChip(view)
        verify(service, timeout(2_000)).updateComment(8, "old more")
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        assertThat(a.marks).containsExactly(8L)
    }

    @Test
    fun `Escape in the Q input restores the comment and a SELECTION item is edited in a card without a new item`() {
        val a = view.annotations
        view.pageItems = listOf(item(8, "old"), item(9, "sel", WebItemKind.SELECTION))
        a.marks = setOf(8L)
        `when`(service.updateComment(anyLong(), anyString())).thenAnswer { item(it.getArgument(0), it.getArgument(1)) }
        annotations.editMarkComment(view, view.pageItems[0])
        a.commentText.setTextAndPlaceCursorAtEnd("old plus")
        annotations.escapeChip(view)
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        verify(service, never()).updateComment(anyLong(), anyString())   // never autosaved: nothing to restore
        a.marks = setOf(9L)
        assertThat(annotations.selectedItem(view)?.kind()).isEqualTo(WebItemKind.SELECTION)
        annotations.editSelectionItem(view, view.pageItems[1])
        assertThat(a.chip).isEqualTo(ChipState.Card(9))
        assertThat(a.commentText.text.toString()).isEqualTo("sel")
        a.commentText.setTextAndPlaceCursorAtEnd("sel!")
        annotations.submitChip(view)
        verify(service, timeout(2_000)).updateComment(9, "sel!")
        verify(service, never()).addItem(anyLong(), anyString(), anyString(), org.mockito.ArgumentMatchers.any(), anyString(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyList())
    }

    @Test
    fun `Escape on the Q hint ends only the chip, the next one clears the selection`() {
        val a = view.annotations
        a.marks = setOf(8L)
        a.chip = ChipLifecycle.marked(8, fresh = false)
        assertThat(a.existingHint).isTrue()
        assertThat(view.hotKeyModes().menuOpen).describedAs("the hint owns no keys").isFalse()
        assertThat(WebHotKeys.resolve(java.awt.event.KeyEvent.VK_ESCAPE, 0, view.hotKeyModes(), false)).isEqualTo(WebAction.EscapeAnnotation)
        assertThat(WebHotKeys.resolve(java.awt.event.KeyEvent.VK_P, 0, view.hotKeyModes(), false)).describedAs("tool keys keep working").isInstanceOf(WebAction.SelectTool::class.java)
        annotations.endChip(view)
        assertThat(a.marks).containsExactly(8L)
        assertThat(escapeStep(a.escapeState(false, false, false))).isEqualTo(EscapeStep.SELECTION)
    }
}
