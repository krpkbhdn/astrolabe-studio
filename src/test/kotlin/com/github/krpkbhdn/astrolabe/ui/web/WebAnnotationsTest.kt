package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.github.krpkbhdn.astrolabe.ui.web.browser.PageScroll
import com.github.krpkbhdn.astrolabe.ui.web.browser.ShotArea
import com.github.krpkbhdn.astrolabe.web.AnnotationLimits
import com.github.krpkbhdn.astrolabe.web.ElementAnchor
import com.github.krpkbhdn.astrolabe.web.WebItemKind
import com.github.krpkbhdn.astrolabe.web.WebItemStatus
import com.github.krpkbhdn.astrolabe.web.WebShape
import kotlinx.coroutines.launch
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/** Gestures, marks, selections, the comment chip, the page box tracking and the send flush, through the real [WebAnnotations] over a fake page and virtual time. */
class WebAnnotationsTest {
    private val fx = AnnotationFixture()
    private val view = fx.view
    private val host = fx.host
    private val annotations = fx.annotations
    private val service = fx.service
    private val a = view.annotations

    private fun neverAdded() = verify(service, never()).addItem(
        anyLong(), anyString(), anyString(), any(), anyString(), anyList(), any(), any(), anyList(), anyList(),
    )

    private fun shapeTarget() = ShapeTarget("rect", emptyList(), emptyList(), 3.0, fx.body, emptyList())

    private fun requested(id: String = "r1", placingBefore: Boolean = false) {
        val points = listOf(GesturePoint(1f, 1f), GesturePoint(9f, 9f))
        var drawing = PendingDrawing().requested(id, AnchorRequest(WebShape.Type.RECT, points, 3.0))
        if (placingBefore) drawing = drawing.requested("r0", AnchorRequest(WebShape.Type.RECT, points, 3.0)).anchored("r0")
        a.drawing = drawing
    }

    private fun anchored(hits: List<Long>?, id: String = "r1") = annotations.onAnchored(view, InspectorMessage.ShapeAnchored(id, shapeTarget(), hits))

    private fun gesture(phase: GesturePhase, x: Float, y: Float) = annotations.onGesture(view, GestureEvent(phase, GesturePoint(x, y), shift = false, ctrl = false))

    private fun drag(vararg through: Pair<Float, Float>) {
        view.layout = PageViewport(400, 300)
        through.forEachIndexed { i, (x, y) ->
            gesture(if (i == 0) GesturePhase.PRESS else GesturePhase.MOVE, x, y)
        }
        gesture(GesturePhase.RELEASE, through.last().first, through.last().second)
    }

    // --- the comment chip ---

    @Test
    fun `a gesture, tool switch, page change or Enter commits the typed text to its own item`() {
        listOf<() -> Unit>(
            { annotations.selectTool(view, WebTool.RECT) },
            { annotations.pageChanged(view) },
            { annotations.submitChip(view) },
            { annotations.endChip(view) },
        ).forEachIndexed { i, action ->
            fx.open(10L + i, "", "text$i")
            action()
            fx.step()
            verify(service).updateComment(10L + i, "text$i")
            assertThat(a.chip).isEqualTo(ChipState.Hidden)
        }
        assertThat(fx.errors).isEmpty()
    }

    @Test
    fun `autosave writes once, an unchanged text is not written again`() {
        fx.open(5, "", "typed")
        annotations.autoSaveChip(view)
        annotations.endChip(view)
        fx.step()
        verify(service, times(1)).updateComment(anyLong(), anyString())
    }

    @Test
    fun `Escape after an autosave writes the baseline back, in order`() {
        fx.open(5, "before", "before and more")
        annotations.autoSaveChip(view)
        annotations.escapeChip(view)
        fx.step()
        assertThat(fx.writtenComments()).containsExactly("before and more", "before")
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
    }

    @Test
    fun `Escape without an autosave writes nothing`() {
        fx.open(5, "before", "before and more")
        annotations.escapeChip(view)
        fx.step()
        verify(service, never()).updateComment(anyLong(), anyString())
    }

    @Test
    fun `a send closes the chip after a queued autosave, so the later text wins and nothing throws`() {
        fx.open(5, "", "ab")
        annotations.autoSaveChip(view)   // queued, not yet written
        a.commentText.setTextAndPlaceCursorAtEnd("abc")
        fx.scope.launch { annotations.flush(view) }
        fx.step()
        assertThat(fx.writtenComments()).containsExactly("ab", "abc")
        assertThat(fx.errors).isEmpty()
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
    }

    @Test
    fun `a comment write queued for a deleted mark is skipped without an error`() {
        fx.open(8, "", "typed")
        view.pageItems = listOf(fx.item(8))
        a.marks = setOf(8L)
        a.deletedMarks += 8L
        annotations.autoSaveChip(view)
        fx.step()
        verify(service, never()).updateComment(anyLong(), anyString())
        assertThat(fx.errors).isEmpty()
    }

    @Test
    fun `deleting a mark whose input is open discards the typed text and writes nothing`() {
        fx.open(8, "", "typed")
        view.pageItems = listOf(fx.item(8))
        a.marks = setOf(8L)
        annotations.deleteMarks(view)
        fx.step()
        verify(service).deleteItem(1, 8)
        verify(service, never()).updateComment(anyLong(), anyString())
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        assertThat(a.commentText.text.toString()).isEmpty()
    }

    @Test
    fun `a failed delete does not silence the comments of the mark that survived`() {
        view.pageItems = listOf(fx.item(8), fx.item(9))
        a.marks = setOf(8L, 9L)
        doThrow(RuntimeException("boom")).`when`(service).deleteItem(1L, 8L)
        annotations.deleteMarks(view)
        fx.step()
        assertThat(fx.errors).containsExactly("boom")
        assertThat(a.deletedMarks).isEmpty()
        assertThat(view.pageItems.map { it.id() }).containsExactly(8L, 9L)
        fx.open(9, "", "still mine")
        annotations.autoSaveChip(view)
        fx.step()
        assertThat(fx.writtenComments()).containsExactly("still mine")
    }

    @Test
    fun `Delete removes only open items of this page, whatever the selection holds`() {
        view.pageItems = listOf(fx.item(8), fx.item(9, kind = WebItemKind.SELECTION))
        a.marks = setOf(8L, 9L, 77L)
        annotations.deleteMarks(view)
        fx.step()
        verify(service).deleteItem(1, 8)
        verify(service).deleteItem(1, 9)
        verify(service, never()).deleteItem(1, 77)
    }

    @Test
    fun `Escape in the hint keeps the mark selected, the next Escape step clears the selection`() {
        a.marks = setOf(8L)
        a.chip = ChipState.Hint(8)
        assertThat(escapeStep(a.escapeState(false, false, false))).describedAs("hint is the nearest thing").isEqualTo(EscapeStep.POPOVER)
        annotations.escapeChip(view)
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        assertThat(a.marks).describedAs("mark stays selected after the first Esc").containsExactly(8L)
        assertThat(escapeStep(a.escapeState(false, false, false))).describedAs("second Esc clears the selection").isEqualTo(EscapeStep.SELECTION)
    }

    @Test
    fun `an existing mark's hint ignores typing and Q opens the input prefilled at the end, Enter and Esc then behave as for a fresh mark`() {
        view.pageItems = listOf(fx.item(8, "old"))
        a.marks = setOf(8L)
        a.chip = ChipState.Hint(8, fresh = false)
        annotations.chipTyped(view, "x")
        assertThat(a.chip).describedAs("typing arms nothing").isEqualTo(ChipState.Hint(8, fresh = false))
        assertThat(a.commentOpen).isFalse()
        `when`(service.updateComment(anyLong(), anyString())).thenAnswer { fx.item(it.getArgument(0), it.getArgument(1)) }
        annotations.editMarkComment(view, annotations.selectedItem(view)!!)
        assertThat(a.chip).isEqualTo(ChipState.Input(8))
        assertThat(a.commentText.text.toString()).isEqualTo("old")
        assertThat(a.commentText.selection.start).isEqualTo(3)
        a.commentText.setTextAndPlaceCursorAtEnd("old more")
        annotations.submitChip(view)
        fx.step()
        verify(service).updateComment(8, "old more")
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        assertThat(a.marks).containsExactly(8L)
    }

    @Test
    fun `Escape in the Q input restores the comment and a SELECTION item is edited in a card without a new item`() {
        view.pageItems = listOf(fx.item(8, "old"), fx.item(9, "sel", WebItemKind.SELECTION))
        a.marks = setOf(8L)
        `when`(service.updateComment(anyLong(), anyString())).thenAnswer { fx.item(it.getArgument(0), it.getArgument(1)) }
        annotations.editMarkComment(view, view.pageItems[0])
        a.commentText.setTextAndPlaceCursorAtEnd("old plus")
        annotations.escapeChip(view)
        fx.step()
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        verify(service, never()).updateComment(anyLong(), anyString())   // never autosaved: nothing to restore
        a.marks = setOf(9L)
        assertThat(annotations.selectedItem(view)?.kind()).isEqualTo(WebItemKind.SELECTION)
        annotations.editSelectionItem(view, view.pageItems[1])
        assertThat(a.chip).isEqualTo(ChipState.Card(9))
        assertThat(a.commentText.text.toString()).isEqualTo("sel")
        a.commentText.setTextAndPlaceCursorAtEnd("sel!")
        annotations.submitChip(view)
        fx.step()
        verify(service).updateComment(9, "sel!")
        neverAdded()
    }

    @Test
    fun `Escape on the Q hint ends only the chip, the next one clears the selection`() {
        a.marks = setOf(8L)
        a.chip = ChipState.Hint(8, fresh = false)
        assertThat(a.existingHint).isTrue()
        annotations.endChip(view)
        assertThat(a.marks).containsExactly(8L)
        assertThat(escapeStep(a.escapeState(false, false, false))).isEqualTo(EscapeStep.SELECTION)
    }

    // --- selecting by pin ---

    @Test
    fun `a pin click selects a drawing, shows its hint and highlights it in the page`() {
        val drawing = fx.item(7)
        view.pageItems = listOf(drawing)
        annotations.selectItem(view, drawing)
        assertThat(a.marks).containsExactly(7L)
        assertThat(a.chip).isEqualTo(ChipState.Hint(7, fresh = false))
        assertThat(fx.queries("setSelectedMarks")).isPositive()
    }

    @Test
    fun `a pin click on an element item selects it without a hint and Delete removes it`() {
        val element = fx.item(8, kind = WebItemKind.ELEMENT)
        view.pageItems = listOf(element)
        annotations.selectItem(view, element)
        assertThat(a.marks).containsExactly(8L)
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        annotations.deleteMarks(view)
        fx.step()
        verify(service).deleteItem(1, 8)
        assertThat(a.marks).isEmpty()
    }

    @Test
    fun `a sent item is not selectable for deletion`() {
        val sent = fx.item(9, kind = WebItemKind.ELEMENT, status = WebItemStatus.SENT)
        view.pageItems = listOf(sent)
        annotations.selectItem(view, sent)
        assertThat(a.marks).isEmpty()
    }

    // --- placing a mark ---

    @Test
    fun `a new mark first commits the previous mark's pending text to its own item, before it asks the page about crossings`() {
        fx.open(5, "", "note for five")
        view.pageItems = listOf(fx.item(3))   // an open drawing to cross: only then is the page asked
        requested()
        anchored(null)
        fx.step()
        assertThat(fx.queries("intersectingMarks")).isEqualTo(1)
        verify(service).updateComment(5, "note for five")   // already written when the crossing query goes out
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
    }

    @Test
    fun `crossings the page sent with the anchor are used without a second query`() {
        view.pageItems = listOf(fx.item(3))
        `when`(fx.addItemAny()).thenReturn(fx.item(8))
        requested()
        anchored(emptyList())
        fx.step()
        assertThat(a.chip).isInstanceOf(ChipState.Hint::class.java)
        assertThat(fx.queries("intersectingMarks")).isZero()
        assertThat(a.chipBox).describedAs("the chip's first target is the drawn stroke").isNotNull()
    }

    @Test
    fun `with an earlier mark still being saved the crossings are asked again`() {
        view.pageItems = listOf(fx.item(3))
        requested(placingBefore = true)
        anchored(emptyList())
        fx.step()
        assertThat(fx.queries("intersectingMarks")).isEqualTo(1)
    }

    @Test
    fun `a new mark on a page without an open drawing does not ask the page about crossings`() {
        requested()
        `when`(fx.addItemAny()).thenReturn(fx.item(8))
        anchored(null)
        fx.step()
        assertThat(fx.queries("intersectingMarks")).isZero()
    }

    @Test
    fun `a freshly placed mark is the selection at once, the page outlines it and Delete removes it without asking`() {
        a.selection = SelectionInfo(listOf(fx.body), 1, Rect(0.0, 0.0, 5.0, 5.0))
        view.pageItems = listOf(fx.item(3))
        `when`(fx.addItemAny()).thenReturn(fx.item(8))
        requested()
        anchored(emptyList())
        fx.step()
        assertThat(a.marks).containsExactly(8L)
        assertThat(a.selection.isEmpty).describedAs("an element selection is dropped").isTrue()
        assertThat(host.scripts).anyMatch { it.contains("setSelectedMarks([8])") }
        assertThat(a.chip).isInstanceOf(ChipState.Hint::class.java)
        annotations.deleteMarks(view)
        fx.step()
        verify(service).deleteItem(1, 8)
        assertThat(a.marks).isEmpty()
        assertThat(a.chip).describedAs("the hint goes with its mark").isEqualTo(ChipState.Hidden)
    }

    @Test
    fun `a mark drawn before a navigation is saved as its own item and never joins a drawing of the new page`() {
        view.pageUrl = "http://localhost/a"
        view.pageKey = pageKeyOf("http://localhost/a")
        view.pageItems = listOf(fx.item(3))
        `when`(fx.addItemAny()).thenReturn(fx.item(8))
        requested()
        anchored(null)   // the page's crossings are unknown: they would be asked
        view.pageKey = pageKeyOf("http://localhost/b")
        view.pageItems = listOf(fx.item(30))   // the new page's own drawing
        fx.step()
        assertThat(fx.queries("intersectingMarks")).isZero()
        verify(service, never()).mergeDrawings(anyLong(), anyList(), anyString(), anyList())
        assertThat(view.pageItems.map { it.id() }).containsExactly(30L)
        assertThat(view.selectedItemId).isNull()
        assertThat(a.marks).isEmpty()
    }

    @Test
    fun `a mark that cannot be saved is reported once and leaves the state clean`() {
        view.pageItems = listOf(fx.item(3))
        `when`(fx.addItemAny()).thenThrow(RuntimeException("boom"))
        requested()
        anchored(emptyList())
        fx.step()
        assertThat(fx.errors).containsExactly("boom")
        assertThat(a.drawing.isEmpty).isTrue()
        assertThat(a.marks).isEmpty()
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        assertThat(a.afterglow).hasSize(1)
        fx.tick(150)
        assertThat(a.afterglow).isEmpty()
        assertThat(a.placeLock.isLocked).isFalse()
    }

    @Test
    fun `a mark the page cannot anchor is reported once and a mark with no answer times out`() {
        a.tool = WebTool.RECT
        drag(10f to 10f, 100f to 100f)
        assertThat(a.drawing.size).isEqualTo(1)
        fx.tick(2_999)
        assertThat(fx.errors).isEmpty()
        assertThat(a.drawing.size).isEqualTo(1)
        fx.tick(1)
        assertThat(fx.errors).containsExactly("That mark could not be placed on the page")
        assertThat(a.drawing.isEmpty).isTrue()
        requested()
        annotations.onAnchored(view, InspectorMessage.ShapeAnchored("r1", null))
        assertThat(fx.errors).hasSize(2)
        assertThat(a.drawing.isEmpty).isTrue()
    }

    @Test
    fun `marks waiting for the page are capped by the service limit`() {
        val small = AnnotationFixture(AnnotationLimits(1, 10, 200, 512, 20.0))
        small.view.annotations.tool = WebTool.RECT
        small.view.layout = PageViewport(400, 300)
        repeat(2) {
            small.annotations.onGesture(small.view, GestureEvent(GesturePhase.PRESS, GesturePoint(10f, 10f), shift = false, ctrl = false))
            small.annotations.onGesture(small.view, GestureEvent(GesturePhase.RELEASE, GesturePoint(90f, 90f), shift = false, ctrl = false))
        }
        assertThat(small.view.annotations.drawing.size).isEqualTo(1)
        assertThat(small.errors).containsExactly("Too many marks are waiting to be placed")
    }

    // --- eager shots ---

    private fun frameReady() {
        view.layout = PageViewport(800, 600)
        host.emitFrame(800, 600, androidx.compose.ui.graphics.Color.White)
        host.captureResult = byteArrayOf(1)
    }

    private fun renderedReply(id: Long) = fx.answer("markBoxesRendered") { InspectorMessage.MarkBoxes(it, listOf(InspectorMessage.MarkBox(id, Rect(100.0, 100.0, 50.0, 40.0)))) }

    @Test
    fun `a mark merged into a drawing re-shoots that drawing from the current frame`() {
        frameReady()
        view.pageItems = listOf(fx.item(3))
        `when`(service.mergeDrawings(anyLong(), anyList(), anyString(), anyList())).thenReturn(fx.item(3))
        requested()
        anchored(listOf(3L))
        fx.step()
        renderedReply(3)
        verify(service).saveScreenshot(eq(3L), any())
        assertThat(host.captureCalls).hasSize(1)
    }

    @Test
    fun `a send waits for a shot in flight and then reports a mark left without one once`() {
        frameReady()
        `when`(fx.addItemAny()).thenReturn(fx.item(8))
        fx.serviceHolds(fx.item(8))
        requested()
        anchored(emptyList())
        fx.step()
        val send = fx.scope.launch { annotations.flush(view) }
        fx.step()
        assertThat(send.isCompleted).describedAs("the page has not drawn the mark yet").isFalse()
        renderedReply(8)
        assertThat(send.isCompleted).isTrue()
        assertThat(fx.errors).containsExactly(MissingShots.NOTICE)   // the service fake never stores the file
    }

    @Test
    fun `with screenshots off a mark is not shot and a send raises no notice and reads no items`() {
        fx.attach = false
        frameReady()
        `when`(fx.addItemAny()).thenReturn(fx.item(8))
        requested()
        anchored(emptyList())
        fx.step()
        fx.scope.launch { annotations.flush(view) }
        fx.step()
        assertThat(fx.queries("markBoxesRendered")).isZero()
        assertThat(fx.errors).isEmpty()
        verify(service, never()).allItems(anyLong())
    }

    // --- limits come from the service ---

    @Test
    fun `a pen stroke is simplified to the service's point limit`() {
        val tight = AnnotationFixture(AnnotationLimits(20, 10, 200, 5, 20.0))
        tight.view.annotations.tool = WebTool.PEN
        tight.view.layout = PageViewport(400, 300)
        val zigzag = (0..100).map { GesturePoint(it * 3f, if (it % 2 == 0) 0f else 20f) }
        tight.annotations.onGesture(tight.view, GestureEvent(GesturePhase.PRESS, zigzag.first(), shift = false, ctrl = false))
        zigzag.drop(1).forEach { tight.annotations.onGesture(tight.view, GestureEvent(GesturePhase.MOVE, it, shift = false, ctrl = false)) }
        tight.annotations.onGesture(tight.view, GestureEvent(GesturePhase.RELEASE, zigzag.last(), shift = false, ctrl = false))
        assertThat(tight.view.annotations.drawing.requests.values.single().points.size).isLessThanOrEqualTo(5)
    }

    @Test
    fun `a union above the service's shape limit becomes an item of its own`() {
        val tight = AnnotationFixture(AnnotationLimits(2, 10, 200, 512, 20.0))
        val line = WebShape(WebShape.Type.RECT, ElementAnchor("a", "/a", "a", null, null, "", "", "", emptyMap()), emptyList(), emptyList(), 3.0, emptyList())
        tight.view.pageItems = listOf(tight.item(3, shapes = listOf(line, line)))
        `when`(tight.addItemAny()).thenReturn(tight.item(8))
        tight.view.annotations.drawing = PendingDrawing().requested("r1", AnchorRequest(WebShape.Type.RECT, listOf(GesturePoint(1f, 1f), GesturePoint(9f, 9f)), 3.0))
        tight.annotations.onAnchored(tight.view, InspectorMessage.ShapeAnchored("r1", ShapeTarget("rect", emptyList(), emptyList(), 3.0, tight.body, emptyList()), listOf(3L)))
        tight.step()
        verify(tight.service, never()).mergeDrawings(anyLong(), anyList(), anyString(), anyList())
        verify(tight.service).addItem(eq(1L), anyString(), anyString(), any(), eq(""), anyList(), any(), eq(WebItemKind.DRAWING), anyList(), anyList())
    }

    // --- drags ---

    @Test
    fun `a drag that returns to its start saves no invisible mark, a pen loop does`() {
        a.tool = WebTool.RECT
        drag(50f to 50f, 150f to 150f, 50f to 50f)
        assertThat(a.drawing.isEmpty).isTrue()
        assertThat(fx.queries("anchorShape")).isZero()
        a.tool = WebTool.PEN
        drag(50f to 50f, 150f to 50f, 150f to 150f, 50f to 150f, 50f to 50f)
        assertThat(a.drawing.size).describedAs("a closed pen loop is a real mark").isEqualTo(1)
    }

    // --- the page selection ---

    @Test
    fun `a page selection opens the feedback popover next to its box at once, keeps the text across a changed selection and loses it with the selection`() {
        annotations.onSelection(view, InspectorMessage.Selection(listOf(fx.body), 1, false, Rect(10.0, 20.0, 30.0, 40.0)))
        assertThat(a.chip).isEqualTo(ChipState.Input(null))
        assertThat(a.chipBox).isEqualTo(Rect(10.0, 20.0, 30.0, 40.0))
        a.commentText.setTextAndPlaceCursorAtEnd("typed")
        annotations.onSelection(view, InspectorMessage.Selection(listOf(fx.body, fx.body), 2, false, Rect(0.0, 0.0, 50.0, 50.0)))
        assertThat(a.chip).isEqualTo(ChipState.Input(null))
        assertThat(a.commentText.text.toString()).isEqualTo("typed")
        annotations.onSelection(view, InspectorMessage.Selection(emptyList(), 0, false, null))
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        assertThat(a.commentText.text.toString()).isEmpty()
    }

    @Test
    fun `Escape in the selection popover discards the text and clears the selection, saving nothing`() {
        fx.select(1)
        a.commentText.setTextAndPlaceCursorAtEnd("typed")
        assertThat(escapeStep(a.escapeState(false, false, false))).isEqualTo(EscapeStep.POPOVER)
        annotations.escapeChip(view)
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        assertThat(a.selection.isEmpty).isTrue()
        assertThat(host.scripts).anyMatch { it.contains("clearSelection") }
        neverAdded()
    }

    @Test
    fun `Save in the selection popover creates one SELECTION item with the typed text, even blank, and closes the popover`() {
        `when`(fx.addItemAny()).thenReturn(fx.item(9, kind = WebItemKind.SELECTION))
        fx.select(1)
        annotations.submitChip(view)
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        fx.step()
        verify(service).addItem(eq(1L), anyString(), anyString(), any(), eq(""), anyList(), any(), eq(WebItemKind.SELECTION), anyList(), anyList())
    }

    @Test
    fun `a selection message during a marquee drag shows no popover yet`() {
        a.gesture = GestureDraft(WebTool.SELECT, GesturePoint(0f, 0f))
        fx.select(1)
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
    }

    @Test
    fun `an extended selection keeps the card open and the typed text and updates the count`() {
        fx.select(1)
        a.commentText.setTextAndPlaceCursorAtEnd("typed")
        fx.select(3)
        assertThat(a.chip).isEqualTo(ChipState.Input(null))
        assertThat(a.commentText.text.toString()).isEqualTo("typed")
        assertThat(a.selection.count).isEqualTo(3)
    }

    @Test
    fun `a selection never shows the auto-save hint chip`() {
        fx.select(2)
        assertThat(a.chip).isNotInstanceOf(ChipState.Hint::class.java)
    }

    @Test
    fun `switching to a drawing tool saves non-blank selection text as one SELECTION item`() {
        `when`(fx.addItemAny()).thenReturn(fx.item(9, kind = WebItemKind.SELECTION))
        fx.select(1)
        a.commentText.setTextAndPlaceCursorAtEnd("note")
        annotations.selectTool(view, WebTool.RECT)
        fx.step()
        verify(service).addItem(eq(1L), anyString(), anyString(), any(), eq("note"), anyList(), any(), eq(WebItemKind.SELECTION), anyList(), anyList())
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
    }

    @Test
    fun `switching to a drawing tool with blank selection text saves nothing and the palette Comment button reopens the card`() {
        fx.select(2)
        annotations.selectTool(view, WebTool.RECT)
        fx.step()
        neverAdded()
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        assertThat(a.selection.count).describedAs("selection survives").isEqualTo(2)
        annotations.openSelectionComment(view)
        assertThat(a.chip).isEqualTo(ChipState.Input(null))
        assertThat(a.commentText.text.toString()).isEmpty()
    }

    @Test
    fun `reopening the card with no selection does nothing`() {
        annotations.openSelectionComment(view)
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
    }

    @Test
    fun `text typed while a selection save is in flight stays in the input`() {
        fx.select(1)
        a.commentText.setTextAndPlaceCursorAtEnd("note")
        a.saving = true
        annotations.submitChip(view)
        assertThat(a.chip).describedAs("Enter is ignored while saving").isEqualTo(ChipState.Input(null))
        assertThat(a.commentText.text.toString()).isEqualTo("note")
        annotations.endChip(view)
        assertThat(a.chip).describedAs("a closing input comes back instead of dropping its text").isEqualTo(ChipState.Input(null))
        assertThat(a.commentText.text.toString()).isEqualTo("note")
        neverAdded()
    }

    @Test
    fun `a failed selection save brings the popover back with its text and creates no second item`() {
        `when`(fx.addItemAny()).thenThrow(RuntimeException("boom"))
        fx.select(1)
        a.commentText.setTextAndPlaceCursorAtEnd("note")
        annotations.submitChip(view)
        fx.step()
        assertThat(fx.errors).containsExactly("boom")
        assertThat(a.chip).isEqualTo(ChipState.Input(null))
        assertThat(a.commentText.text.toString()).isEqualTo("note")
        assertThat(a.saving).isFalse()
        verify(service, times(1)).addItem(anyLong(), anyString(), anyString(), any(), anyString(), anyList(), any(), any(), anyList(), anyList())
    }

    // --- documents and pages ---

    @Test
    fun `a new document at the same address drops the selected marks`() {
        a.marks = setOf(8L)
        a.chip = ChipState.Hint(8)
        annotations.documentChanged(view)
        assertThat(a.marks).isEmpty()
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
    }

    @Test
    fun `a reload drops the selection card, the drag and the selection but keeps the tool`() {
        a.tool = WebTool.SELECT
        fx.select(2)
        a.gesture = GestureDraft(WebTool.SELECT, GesturePoint(0f, 0f))
        annotations.documentChanged(view)
        assertThat(a.chip).isEqualTo(ChipState.Hidden)
        assertThat(a.selection.isEmpty).isTrue()
        assertThat(a.gesture).isNull()
        assertThat(a.tool).isEqualTo(WebTool.SELECT)
        assertThat(a.commentOpen).isFalse()
    }

    // --- following the page box ---

    private fun markBox(id: Long, x: Double) = { reqId: String -> InspectorMessage.MarkBoxes(reqId, listOf(InspectorMessage.MarkBox(id, Rect(x, 0.0, 10.0, 10.0)))) }

    private fun selectExistingMark() {
        view.pageItems = listOf(fx.item(7))
        annotations.selectItem(view, view.pageItems.single())
        fx.step()
    }

    @Test
    fun `the box poll slows down while the box stands still, speeds up on a change and keeps one query in flight`() {
        selectExistingMark()
        assertThat(fx.queries("markBoxes")).isEqualTo(1)
        fx.answer("markBoxes", markBox(7, 0.0))
        repeat(10) {
            fx.tick(50)
            assertThat(view.annotations.markWaiters).hasSize(1)
            fx.answer("markBoxes", markBox(7, 0.0))
        }
        val before = fx.queries("markBoxes")
        fx.tick(200)
        assertThat(fx.queries("markBoxes")).describedAs("a steady box is polled slowly").isEqualTo(before)
        fx.tick(50)
        assertThat(fx.queries("markBoxes")).isEqualTo(before + 1)
        fx.answer("markBoxes", markBox(7, 40.0))
        fx.tick(50)
        assertThat(fx.queries("markBoxes")).describedAs("a moved box is polled fast again").isEqualTo(before + 2)
    }

    @Test
    fun `a box the page does not know hides the chip only after the miss limit and the poll goes on slowly`() {
        selectExistingMark()
        fx.answer("markBoxes", markBox(7, 0.0))
        repeat(9) {
            fx.tick(50)
            fx.answer("markBoxes") { InspectorMessage.MarkBoxes(it, emptyList()) }
        }
        assertThat(a.chipBox).describedAs("nine misses in a row do not hide it").isNotNull()
        fx.tick(50)
        fx.answer("markBoxes") { InspectorMessage.MarkBoxes(it, emptyList()) }
        assertThat(a.chipBox).isNull()
        val before = fx.queries("markBoxes")
        fx.tick(200)
        assertThat(fx.queries("markBoxes")).isEqualTo(before)
        fx.tick(50)
        assertThat(fx.queries("markBoxes")).describedAs("still looking, so a scroll back brings the chip back").isEqualTo(before + 1)
    }

    @Test
    fun `the box poll ends with its chip and with the view`() {
        selectExistingMark()
        fx.answer("markBoxes", markBox(7, 0.0))
        annotations.endChip(view)
        val before = fx.queries("markBoxes")
        fx.tick(1_000)
        assertThat(fx.queries("markBoxes")).isEqualTo(before)
        assertThat(a.boxJob!!.isCompleted).isTrue()
        annotations.selectItem(view, view.pageItems.single())
        fx.step()
        a.dispose()
        assertThat(a.boxJob).isNull()
        fx.tick(1_000)
        assertThat(a.markWaiters).isEmpty()
    }
}
