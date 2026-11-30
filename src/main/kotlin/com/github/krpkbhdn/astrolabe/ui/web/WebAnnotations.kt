package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.github.krpkbhdn.astrolabe.ui.state.runGuarded
import com.github.krpkbhdn.astrolabe.ui.web.browser.ShotLimits
import com.github.krpkbhdn.astrolabe.web.ElementAnchor
import com.github.krpkbhdn.astrolabe.web.WebItem
import com.github.krpkbhdn.astrolabe.web.WebItemKind
import com.github.krpkbhdn.astrolabe.web.WebItemStatus
import com.github.krpkbhdn.astrolabe.web.WebReviewService
import com.github.krpkbhdn.astrolabe.web.WebShape
import com.github.krpkbhdn.astrolabe.web.WebViewport
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory

private val LOG = LoggerFactory.getLogger(WebAnnotations::class.java)
private const val ANCHOR_TIMEOUT_MILLIS = 3_000L
private const val SETTLE_TIMEOUT_MILLIS = 3_000L
private const val SAVING_POLL_MILLIS = 50L
private const val CHIP_TRACK_FAST_MILLIS = 50L
private const val CHIP_TRACK_SLOW_MILLIS = 250L   // a box that stopped moving, or is out of view, is polled this slowly
private const val CHIP_TRACK_STEADY_ANSWERS = 10   // unchanged answers in a row before the slow interval
private const val BOX_MISS_LIMIT = 10
private const val RENDER_HOLD_MILLIS = 150L   // the app keeps painting a saved mark this long so the page's own frame can arrive first
private const val UNPLACED = "That mark could not be placed on the page"
private const val TOO_MANY = "Too many marks are waiting to be placed"

/** What saving a selection takes along, so the input can close at once and come back if the save fails. */
private class SelectionSnapshot(val text: String, val elements: List<ElementTarget>, val container: ElementTarget?) {
    val targets: List<ElementAnchor> get() = elements.map { it.toAnchor() }
    val anchor: ElementAnchor? get() = container?.toAnchor() ?: elements.firstOrNull()?.toAnchor()
}

/**
 * Drawing and selecting on the page: turns canvas gestures into marks anchored by the page and saved at once as DRAWING items (a mark
 * crossing saved ones joins the lowest-id one), selects and deletes saved marks, and saves a page selection as a SELECTION item. An
 * annotated screenshot is taken lazily, once per changed item when the feedback is sent (never per change; see [WebAnnotationShots]).
 * Service calls run on [ioContext], off the UI thread.
 */
internal class WebAnnotations(
    private val service: WebReviewService,
    limits: () -> ShotLimits,
    private val scope: CoroutineScope,
    private val reportError: (String) -> Unit,
    private val stopPick: (WebView) -> Unit,
    canShoot: (WebView) -> Boolean,
    private val pushPins: (WebView) -> Unit,
    private val ioContext: CoroutineContext = Dispatchers.IO,
) {
    private val screenshots = WebAnnotationShots(service, limits, ioContext, canShoot)
    private val comments = WebAnnotationComments(service, scope, ioContext, reportError)

    /** Switching tool ends a drag in progress and pick mode, which compete for the same clicks. */
    fun selectTool(view: WebView, tool: WebTool) {
        val a = view.annotations
        if (a.tool == tool) return
        endChip(view)
        cancelGesture(view)
        view.host.runScript(InspectorBridge.clearRingPreview())
        a.tool = tool
        if (tool != WebTool.POINTER && view.toggles.pick) stopPick(view)
    }

    fun cancelGesture(view: WebView) {
        val a = view.annotations
        val gesture = a.gesture ?: return
        a.gesture = null
        a.frames.drop()
        if (gesture.tool == WebTool.SELECT) view.host.runScript(InspectorBridge.marquee("cancel", Rect(0.0, 0.0, 0.0, 0.0), selectMode(false)))
    }

    fun onGesture(view: WebView, event: GestureEvent) {
        val a = view.annotations
        val layout = view.layout ?: return
        if (a.saving) return   // a save in flight owns the selection
        val bounds = GestureRect(0f, 0f, layout.widthCss.toFloat(), layout.heightCss.toFloat())
        val point = AnnotationGesture.clamp(event.point, bounds)
        when (event.phase) {
            GesturePhase.PRESS -> press(view, a.tool, point)
            GesturePhase.MOVE -> move(view, a.tool, point, event)
            GesturePhase.RELEASE -> release(view, point, event, bounds)
            GesturePhase.LEAVE -> if (a.tool == WebTool.RING) {
                a.frames.drop()
                view.host.runScript(InspectorBridge.clearRingPreview())
            }
        }
    }

    private fun press(view: WebView, tool: WebTool, point: GesturePoint) {
        // drawing never waits for the chip: its text is committed first; a new selection gesture keeps the selection's popover (Ctrl adds, the count updates)
        if (!(tool == WebTool.SELECT && view.annotations.chip == ChipState.Input(null))) endChip(view)
        if (tool == WebTool.RING) return submit(view, WebShape.Type.RING, listOf(point))
        if (tool.isDrag) view.annotations.gesture = GestureDraft(tool, point, stroke = if (tool == WebTool.PEN) StrokeDraft(point) else null)
    }

    private fun move(view: WebView, tool: WebTool, point: GesturePoint, event: GestureEvent) {
        val a = view.annotations
        val gesture = a.gesture
        if (gesture == null) {
            if (tool == WebTool.RING) a.frames.post(scope, view.host, InspectorBridge.ringPreview(point.x.toDouble(), point.y.toDouble()))
            return
        }
        val next = gesture.moved(point, event.shift)
        a.gesture = next
        if (tool == WebTool.SELECT && next.dragged) a.frames.post(scope, view.host, InspectorBridge.marquee("preview", next.marquee(), selectMode(event.ctrl)))
    }

    private fun release(view: WebView, point: GesturePoint, event: GestureEvent, bounds: GestureRect) {
        val a = view.annotations
        val gesture = a.gesture?.moved(point, event.shift) ?: return
        a.gesture = null
        a.frames.drop()
        val type = gesture.tool.shapeType()
        when {
            gesture.tool == WebTool.SELECT ->
                if (gesture.dragged) view.host.runScript(InspectorBridge.marquee("commit", gesture.marquee(), selectMode(event.ctrl)))
                else selectAt(view, point, event.ctrl)
            // a drag that came back to its start is a zero-size shape: only a pen keeps a closed loop
            type != null && gesture.dragged && (gesture.tool == WebTool.PEN || !AnnotationGesture.isClick(gesture.start, gesture.end)) ->
                submit(view, type, gesture.points(bounds, service.annotationLimits().maxPoints()))
        }
    }

    /** A click with Select: a saved mark under the point wins, otherwise the page selects the element there. */
    private fun selectAt(view: WebView, point: GesturePoint, ctrl: Boolean) {
        scope.launch {
            // the page is untrusted: only a saved open drawing of this page can be selected
            val hit = askPage<InspectorMessage.MarkHit>(view) { InspectorBridge.hitMark(it, point.x.toDouble(), point.y.toDouble()) }?.id?.takeIf { it in openDrawings(view) }
            if (hit != null) return@launch selectMark(view, hit, ctrl)
            if (!ctrl) clearMarks(view)
            view.host.runScript(InspectorBridge.selectAt(point.x.toDouble(), point.y.toDouble(), selectMode(ctrl)))
        }
    }

    private fun openDrawings(view: WebView): Set<Long> =
        view.pageItems.filter { it.kind() == WebItemKind.DRAWING && it.status() == WebItemStatus.OPEN }.map { it.id() }.toSet()

    /** Open items of any kind on this page: what Delete may remove (a pin click selects element and selection items too). */
    private fun openItems(view: WebView): Set<Long> = view.pageItems.filter { it.status() == WebItemStatus.OPEN }.map { it.id() }.toSet()

    /** A click on an item's numbered pin selects it like a click on its mark: Delete and Backspace remove it at once, a drawing shows its hint. */
    fun selectItem(view: WebView, item: WebItem) {
        if (item.id() !in openItems(view)) return clearMarks(view)
        selectMark(view, item.id(), false)
    }

    private fun selectMark(view: WebView, id: Long, ctrl: Boolean) {
        val a = view.annotations
        endChip(view)
        dropElementSelection(view)
        a.marks = MarkSelection.click(a.marks, id, ctrl)
        view.host.runScript(InspectorBridge.setSelectedMarks(a.marks.sorted()))
        endMarkHint(a)
        if (!ctrl && id in openDrawings(view)) showHint(view, id, null, fresh = false)
    }

    /** Selecting a mark leaves no element selection (nor its popover) behind. */
    private fun dropElementSelection(view: WebView) {
        val a = view.annotations
        if (a.selection.isEmpty) return
        dropSelectionInput(a)
        a.selection = SelectionInfo.NONE
        view.host.runScript(InspectorBridge.clearSelection())
    }

    private fun clearMarks(view: WebView) {
        val a = view.annotations
        if (a.marks.isEmpty()) return
        a.marks = emptySet()
        view.host.runScript(InspectorBridge.setSelectedMarks(emptyList()))
        endMarkHint(a)
    }

    /** The hint of a mark lives as long as that mark is the selection. */
    private fun endMarkHint(a: AnnotationState) {
        if (a.chip is ChipState.Hint) a.chip = ChipLifecycle.selectionCleared(a.chip)
    }

    /** A mark that was just saved is THE selection (so Delete removes it at once): the page highlights it and any element selection is dropped. */
    private fun selectPlaced(view: WebView, id: Long) {
        dropElementSelection(view)
        view.annotations.marks = setOf(id)
        view.host.runScript(InspectorBridge.setSelectedMarks(listOf(id)))
    }

    /** Items that no longer need an annotated screenshot (deleted elsewhere, e.g. from the items panel). */
    fun cancelShots(view: WebView, ids: Collection<Long>) = ids.forEach(view.annotations.shots::cancel)

    /** Delete on selected marks: removed without asking, screenshots pending for them are dropped. */
    fun deleteMarks(view: WebView) {
        val a = view.annotations
        val ids = a.marks.filter { it in openItems(view) }.toSet()
        if (ids.isEmpty()) return clearMarks(view)
        val chip = a.chip
        if ((chip is ChipState.Input && chip.itemId in ids) || (chip is ChipState.Card && chip.itemId in ids)) {   // its text goes with the mark: nothing to write to a deleted item
            a.chip = ChipState.Hidden
            a.commentText.clearText()
        } else {
            endChip(view)
        }
        clearMarks(view)
        cancelShots(view, ids)
        a.deletedMarks += ids   // a comment write still queued for them is skipped
        if (view.selectedItemId in ids) view.selectedItemId = null
        scope.launch {
            val pending = ids.toMutableSet()
            // a failed delete must not silence the comments of its mark, so only a pending or done one stays in deletedMarks
            runGuarded({ message -> a.deletedMarks -= pending; reportError(message) }) {
                // under the place lock: a write already running for one of them finishes before it is deleted
                a.placeLock.withLock {
                    try {
                        ids.forEach {
                            ioContext.io { service.deleteItem(view.projectId, it) }
                            pending -= it
                        }
                    } finally {
                        view.pageItems = view.pageItems.filter { it.id() in pending || it.id() !in ids }   // the pins follow from memory; the service listener reloads the lists once
                        pushPins(view)
                    }
                }
            }
        }
    }

    private fun submit(view: WebView, type: WebShape.Type, points: List<GesturePoint>) {
        val a = view.annotations
        if (points.isEmpty()) return
        if (a.drawing.size >= service.annotationLimits().maxShapes()) return reportError(TOO_MANY)
        val reqId = UUID.randomUUID().toString()
        a.drawing = a.drawing.requested(reqId, AnchorRequest(type, points, DRAW_WIDTH_CSS))
        view.host.runScript(InspectorBridge.anchorShape(reqId, type.name, points.map { PointDto(it.x.toDouble(), it.y.toDouble()) }, DRAW_WIDTH_CSS))
        scope.launch {
            delay(ANCHOR_TIMEOUT_MILLIS)
            if (a.drawing.awaiting(reqId)) {
                a.drawing = a.drawing.settled(reqId)
                reportError(UNPLACED)
            }
        }
    }

    /** The page's answer; only an id this view issued is taken, and the page is untrusted anyway, so its shape is validated and capped like any message. */
    fun onAnchored(view: WebView, message: InspectorMessage.ShapeAnchored) {
        val a = view.annotations
        if (!a.drawing.awaiting(message.reqId)) return
        val request = a.drawing.requests.getValue(message.reqId)
        val shape = message.shape?.toShape()
        if (shape == null) {
            a.drawing = a.drawing.settled(message.reqId)
            return reportError(UNPLACED)
        }
        // the page's crossings are current only when no earlier mark is still being saved: that one is not in the page yet
        val pageHits = message.hits.takeIf { a.drawing.placing.isEmpty() }
        a.drawing = a.drawing.anchored(message.reqId)
        val url = view.pageUrl
        val title = view.pageTitle
        val viewport = view.currentViewport()
        comments.chain(view) {   // placed after every comment write queued before it
            try {
                runGuarded(reportError) { a.placeLock.withLock { place(view, request, shape, pageHits, url, title, viewport) } }
            } finally {
                a.afterglow = a.afterglow + request   // still painted by the app until the page's frame has surely arrived
                a.drawing = a.drawing.settled(message.reqId)
                scope.launch {
                    delay(RENDER_HOLD_MILLIS)
                    a.afterglow = a.afterglow - request
                }
            }
        }
    }

    /** Saves the mark at once: into the lowest-id saved drawing it crosses, else as an item of its own. */
    private suspend fun place(view: WebView, request: AnchorRequest, shape: WebShape, pageHits: List<Long>?, url: String, title: String, viewport: WebViewport?) {
        val a = view.annotations
        comments.commitChipInline(view)   // the previous mark's text goes to ITS item before this mark can merge it away
        // a mark drawn before a navigation never joins a drawing of the page that replaced its own
        val candidates = if (pageKeyOf(url) != view.pageKey) emptyList() else view.pageItems
            .filter { it.kind() == WebItemKind.DRAWING && it.status() == WebItemStatus.OPEN }.map { MergeCandidate(it.id(), it.shapes(), it.comment()) }
        // the page answered with the crossings already; only without them (an older page, or an unsaved mark ahead) is it asked again
        val hits = if (candidates.isEmpty()) emptyList() else pageHits ?: askPage<InspectorMessage.MarksIntersect>(view) {
            InspectorBridge.intersectingMarks(it, request.type.name, request.points.map { p -> PointDto(p.x.toDouble(), p.y.toDouble()) }, request.width)
        }?.ids.orEmpty()
        val plan = MarkMerge.decide(shape, hits, candidates, service.annotationLimits().maxShapes())
        val (item, absorbed) = ioContext.io { persist(plan, view.projectId, url, title, shape, viewport) }
        absorbed.forEach(a.shots::cancel)
        a.marks = a.marks - absorbed.toSet()
        a.shots.mark(item.id())
        if (pageKeyOf(url) != view.pageKey) return   // the page changed meanwhile: the item belongs to the page left, its list reloads from the service
        val kept = view.pageItems.filter { it.id() !in absorbed }   // the saved item goes into the page's list from memory; no reload per mark
        view.pageItems = if (kept.any { it.id() == item.id() }) kept.map { if (it.id() == item.id()) item else it } else kept + item
        pushPins(view)
        view.selectedItemId = item.id()
        selectPlaced(view, item.id())   // right after drawing the mark is selected: Delete removes it, the page outlines it
        if (a.gesture == null && a.chip !is ChipState.Input) showHint(view, item.id(), MarkBounds.of(request.type, request.points, request.width), fresh = true)
    }

    /** Blocking; the merge is one transaction, and a drawing that cannot take the union (sent, older revision, over a limit) leaves the mark an item of its own, never lost. */
    private fun persist(plan: MarkPlacement, projectId: Long, url: String, title: String, shape: WebShape, viewport: WebViewport?): Pair<WebItem, List<Long>> {
        if (plan is MarkPlacement.Merge) {
            try {
                return service.mergeDrawings(plan.targetId, plan.shapes, plan.comment, plan.absorbed) to plan.absorbed
            } catch (_: IllegalStateException) {
                LOG.debug("Merge refused, the mark becomes an item of its own")
            } catch (_: IllegalArgumentException) {
                LOG.debug("Merge refused, the mark becomes an item of its own")
            }
        }
        val item = service.addItem(projectId, url, title, shape.anchor(), "", emptyList(), viewport, WebItemKind.DRAWING, listOf(shape), emptyList())
        return item to emptyList()
    }

    fun onMarkReply(view: WebView, reqId: String, message: InspectorMessage) {
        view.annotations.markWaiters.remove(reqId)?.complete(message)
    }

    fun onSelection(view: WebView, message: InspectorMessage.Selection) {
        val a = view.annotations
        a.selection = SelectionInfo.of(message)
        if (!a.selection.isEmpty) clearMarks(view)
        if (a.selection.isEmpty) dropSelectionInput(a)
        // a selection opens the standard feedback popover right away, next to its elements; not while the marquee is still being dragged
        if (!a.selection.isEmpty && a.gesture == null && a.chip == ChipState.Hidden) {
            a.commentText.clearText()
            a.chip = ChipState.Input(null)
            a.chipBox = a.selection.bbox?.takeIf { it.w > 0 || it.h > 0 }
            trackSelection(view)
        }
    }

    /** The selection's popover goes with the selection, its text with it. */
    private fun dropSelectionInput(a: AnnotationState) {
        if (a.chip != ChipState.Input(null)) return
        a.chip = ChipState.Hidden
        a.commentText.clearText()
    }

    fun clearSelection(view: WebView) {
        dropSelectionInput(view.annotations)
        view.annotations.selection = SelectionInfo.NONE
        clearMarks(view)
        view.host.runScript(InspectorBridge.clearSelection())
    }

    /** A new document (also at the same URL) starts with none of the old selection, marks or drag: the page has reset its own state. */
    fun documentChanged(view: WebView) {
        endChip(view)   // the typed text still belongs to its item
        view.annotations.reset()
    }

    /** A new page has none of the old marks. */
    fun pageChanged(view: WebView) {
        val a = view.annotations
        val hadMarks = a.marks.isNotEmpty()
        endChip(view)   // the typed text still belongs to its item on the page being left
        a.reset()
        if (hadMarks) view.host.runScript(InspectorBridge.setSelectedMarks(emptyList()))
    }

    // --- the comment chip ---

    /** [firstBox] (the drawn stroke's own bounds) places the chip at once; the page's reply then keeps it exact. */
    private fun showHint(view: WebView, itemId: Long, firstBox: Rect?, fresh: Boolean) {
        val a = view.annotations
        a.chipBox = firstBox   // before the chip exists, so it is never shown without a place
        a.chip = ChipState.Hint(itemId, fresh)
        trackMark(view, itemId, firstBox)
    }

    private fun trackMark(view: WebView, itemId: Long, firstBox: Rect?) {
        val a = view.annotations
        trackBox(view, firstBox, { (a.chip as? ChipState.Hint)?.itemId == itemId || a.chip == ChipState.Input(itemId) }) {
            askPage<InspectorMessage.MarkBoxes>(view) { InspectorBridge.markBoxes(it, listOf(itemId)) }?.let { r -> r.boxes.firstOrNull { it.id == itemId }?.rect }
        }
    }

    /** The popover of the page selection follows the selection's visible box (the selection message's own box places it at once). */
    private fun trackSelection(view: WebView) {
        val a = view.annotations
        trackBox(view, a.selection.bbox?.takeIf { it.w > 0 || it.h > 0 }, { a.chip == ChipState.Input(null) }) {
            askPage<InspectorMessage.SelectionBox>(view) { InspectorBridge.selectionBox(it) }?.box
        }
    }

    /**
     * Keeps [AnnotationState.chipBox] at the box the chip comments on while [alive], so the chip follows it on scroll and resize; one query in
     * flight at a time, every [CHIP_TRACK_FAST_MILLIS] while the box changes and every [CHIP_TRACK_SLOW_MILLIS] once it stands still. A page that
     * does not know the box for a moment (a pin not drawn yet) does not hide the chip: only [BOX_MISS_LIMIT] answers in a row without one do,
     * and the poll goes on slowly so a scroll back brings the chip back. It ends with the chip, the tab or the view.
     */
    private fun trackBox(view: WebView, firstBox: Rect?, alive: () -> Boolean, fetch: suspend () -> Rect?) {
        val a = view.annotations
        a.boxJob?.cancel()
        a.chipBox = firstBox
        a.boxJob = scope.launch {
            var misses = 0
            var steady = 0
            while (view.shown && alive()) {
                val box = fetch()
                if (box != null) {
                    misses = 0
                    if (box != a.chipBox) {
                        a.chipBox = box
                        steady = 0
                    } else {
                        steady++
                    }
                } else if (++misses >= BOX_MISS_LIMIT) {
                    a.chipBox = null
                }
                delay(if (steady >= CHIP_TRACK_STEADY_ANSWERS || misses >= BOX_MISS_LIMIT) CHIP_TRACK_SLOW_MILLIS else CHIP_TRACK_FAST_MILLIS)
            }
            a.chipBox = null
        }
    }

    /** The first printable key of a hint: the input opens on the item's own comment, the typed text [insert] after it. */
    fun chipTyped(view: WebView, insert: String) {
        val a = view.annotations
        val hint = a.chip as? ChipState.Hint ?: return
        if (!hint.fresh) return   // an existing mark's hint arms no typing; Q opens it
        val existing = view.pageItems.firstOrNull { it.id() == hint.itemId }?.comment().orEmpty()
        a.chipBaseline = existing
        a.chipSaved = existing
        a.commentText.setTextAndPlaceCursorAtEnd(existing + insert)
        a.chip = ChipLifecycle.typed(hint)
    }

    /** The text typed so far is written after a quiet moment (the chip's debounce calls this), so nothing depends on a later key. */
    fun autoSaveChip(view: WebView) {
        val a = view.annotations
        val pending = CommentCommit.pending(a.chip, a.commentText.text.toString(), a.chipSaved) ?: return
        val before = a.chipSaved
        a.chipSaved = pending.text   // counted as saved at once so an Esc right after still writes the baseline back
        comments.queue(view, pending) { a.chipSaved = before }
    }

    /** The one open item the selection holds; null for none or several. */
    fun selectedItem(view: WebView): WebItem? =
        view.annotations.marks.singleOrNull()?.let { id -> view.pageItems.firstOrNull { it.id() == id && it.status() == WebItemStatus.OPEN } }

    /** True while the comment of a fresh mark is still the way in (typing), so Q keeps its old meaning there. */
    fun freshHint(view: WebView): Boolean = (view.annotations.chip as? ChipState.Hint)?.fresh == true

    /** Q on a selected existing mark: the same input as a fresh mark's, filled with its comment, the cursor at the end. */
    fun editMarkComment(view: WebView, item: WebItem) {
        val a = view.annotations
        if (a.chip is ChipState.Input || a.chip is ChipState.Card) return
        val box = a.chipBox.takeIf { (a.chip as? ChipState.Hint)?.itemId == item.id() }
        endChip(view)
        a.chipBaseline = item.comment()
        a.chipSaved = item.comment()
        a.commentText.setTextAndPlaceCursorAtEnd(item.comment())
        a.chip = ChipState.Input(item.id())
        trackMark(view, item.id(), box)
    }

    /** Q on a selected SELECTION item: the standard feedback card with the saved comment; Save writes it to this item, never a new one. */
    fun editSelectionItem(view: WebView, item: WebItem) {
        val a = view.annotations
        if (a.chip is ChipState.Input || a.chip is ChipState.Card) return
        endChip(view)
        a.boxJob?.cancel()
        a.chipBaseline = item.comment()
        a.chipSaved = item.comment()
        a.commentText.setTextAndPlaceCursorAtEnd(item.comment())
        val spot = view.lastPointer?.page
        val centre = view.layoutCentre()
        a.chipBox = Rect(spot?.x?.toDouble() ?: centre.x.toDouble(), spot?.y?.toDouble() ?: centre.y.toDouble(), 1.0, 1.0)   // shortcut: static near the pointer (the pin just clicked), not tracked on scroll
        a.chip = ChipState.Card(item.id())
    }

    /** Enter or Save: writes the comment and closes the input. */
    fun submitChip(view: WebView) {
        val a = view.annotations
        if (a.chip is ChipState.Card) return endChip(view)
        val input = a.chip as? ChipState.Input ?: return
        if (input.itemId != null) return endChip(view)
        if (a.saving) return   // a save in flight owns the selection; the typed text stays in the input
        val text = a.commentText.text.toString()   // a selection saves even without text, as the Save button of the popover says
        a.chip = ChipState.Hidden
        a.commentText.clearText()
        saveSelection(view, text)
    }

    /** Esc, the only discard: the text typed since the chip opened is dropped (an autosave of it is written back); a mark stays selected, a page selection is cleared with its popover. */
    fun escapeChip(view: WebView) {
        val a = view.annotations
        if (a.chip == ChipState.Input(null)) return clearSelection(view)
        val revert = CommentCommit.revert(a.chip, a.chipBaseline, a.chipSaved)
        a.chip = ChipState.Hidden
        a.commentText.clearText()
        revert?.let { comments.queue(view, it) }
    }

    /** A new gesture, tool switch, delete, page change, focus loss or Enter: an open input is committed, then the chip goes. */
    fun endChip(view: WebView) {
        val a = view.annotations
        val state = a.chip
        if (state == ChipState.Hidden) return
        a.chip = ChipState.Hidden
        val text = a.commentText.text.toString()
        a.commentText.clearText()
        if (state is ChipState.Input && state.itemId == null) {
            if (text.isNotBlank()) saveSelection(view, text)
            return
        }
        CommentCommit.pending(state, text, a.chipSaved)?.let { comments.queue(view, it) }
    }

    fun openSelectionComment(view: WebView) {
        val a = view.annotations
        if (a.selection.isEmpty) return
        endChip(view)
        a.commentText.clearText()
        a.chip = ChipState.Input(null)
        trackSelection(view)
    }

    private fun saveSelection(view: WebView, text: String) {
        val a = view.annotations
        val snapshot = SelectionSnapshot(text, a.selection.elements, a.selection.anchor)
        val anchor = snapshot.anchor ?: return
        if (a.saving) return restore(view, snapshot)   // one save at a time, and the typed text is never dropped silently
        val url = view.pageUrl
        val title = view.pageTitle
        val viewport = view.currentViewport()
        a.saving = true
        scope.launch {
            try {
                var saved: WebItem? = null
                runGuarded({ message -> restore(view, snapshot); reportError(message) }) {   // only a failed save brings the popover back
                    saved = ioContext.io {
                        service.addItem(view.projectId, url, title, anchor, snapshot.text, emptyList(), viewport, WebItemKind.SELECTION, emptyList(), snapshot.targets)
                    }
                }
                val item = saved ?: return@launch
                runGuarded(reportError) {   // the item exists now: a failure here is reported once and never reopens the popover (a second save would duplicate it)
                    view.selectedItemId = item.id()
                    val shot = try {   // while the selection still stands: the page forgets it in clearSelection
                        SelectionShot(askPage<InspectorMessage.CaptureBoxes>(view) { InspectorBridge.captureBoxes(it) }, ioContext.io { view.host.scrollOffset() })
                    } finally {
                        clearSelection(view)
                    }
                    scope.launch {   // queued behind other shots; the next gesture never waits for it
                        val outcome = screenshots.attach(view, item, shot)
                        if (outcome == ShotOutcome.BUSY || outcome == ShotOutcome.FAILED) reportError(ShotOutcome.MISSING_NOTICE)   // never retried: the box is gone with the selection
                    }
                }
            } finally {
                a.saving = false
            }
        }
    }

    private fun restore(view: WebView, snapshot: SelectionSnapshot) {
        val a = view.annotations
        if (a.chip != ChipState.Hidden) return
        a.chip = ChipState.Input(null)
        a.commentText.setTextAndPlaceCursorAtEnd(snapshot.text)
        trackSelection(view)
    }

    /**
     * Before a send: the open comment is saved and the annotated screenshot of every item changed since its last one is taken now, so the
     * agent never gets a stale or missing image; nothing changed means nothing to do. A shot that could not be taken stays pending for the
     * next send. This is the only place that tells the user about a missing shot, once for the whole send.
     */
    suspend fun flush(view: WebView) {
        val a = view.annotations
        val settled = withTimeoutOrNull(SETTLE_TIMEOUT_MILLIS) {
            comments.drain(view)   // a queued comment write lands before the chip is closed, through the same chain
            endChip(view)   // a selection comment is saved as an item first
            comments.drain(view)
            while (a.saving) delay(SAVING_POLL_MILLIS)
            a.placeLock.withLock { }   // marks still being placed
            true
        }
        val missing = if (settled == null) listOf(ShotOutcome.FAILED).takeUnless { a.shots.isEmpty() }.orEmpty() else screenshots.flush(view)
        ShotOutcome.sendNotice(missing)?.let(reportError)
    }
}
