package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.krpkbhdn.astrolabe.ui.web.browser.WebPageHost
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

private const val FRAME_MILLIS = 16L

/** Latest-wins script sender: at most one script per frame reaches the page while the pointer moves. */
internal class FrameScript {
    private val pending = AtomicReference<String?>()
    private val scheduled = AtomicBoolean()

    fun post(scope: CoroutineScope, host: WebPageHost, script: String) {
        pending.set(script)
        if (!scheduled.compareAndSet(false, true)) return
        scope.launch {
            delay(FRAME_MILLIS)
            scheduled.set(false)
            pending.getAndSet(null)?.let(host::runScript)
        }
    }

    fun drop() = pending.set(null)
}

/** Observable annotation state of one browser: the active tool, the drag in progress, the marks being placed, the page's selection, the selected marks and the comment chip. */
class AnnotationState {
    var tool by mutableStateOf(WebTool.POINTER)
        internal set
    internal var gesture by mutableStateOf<GestureDraft?>(null)
    internal var drawing by mutableStateOf(PendingDrawing())

    /** Saved marks the app keeps painting for a moment until the page has drawn them, so there is no gap between the two. */
    internal var afterglow by mutableStateOf(emptyList<AnchorRequest>())
    internal var selection by mutableStateOf(SelectionInfo.NONE)

    /** Ids of the saved drawings the Select tool picked, ascending. */
    internal var marks by mutableStateOf(emptySet<Long>())
    internal var chip by mutableStateOf<ChipState>(ChipState.Hidden)

    /** The chip's input; its own state, so an element draft in `WebView.comment` is never touched. */
    internal val commentText = TextFieldState()

    /** The item's comment when the input opened (Esc restores it) and the text last written for it (autosave writes only a change). */
    internal var chipBaseline = ""
    internal var chipSaved = ""
    var saving by mutableStateOf(false)
        internal set
    internal val frames = FrameScript()

    /** Placing marks one after the other lets each see the one before it when looking for crossings. */
    internal val placeLock = Mutex()
    internal val shotLock = Mutex()
    /** Tail of the ordered work chain (comment writes and mark placements): launched from the UI thread, they must reach the store in call order. */
    internal var commentWrites: Job? = null

    /** Marks whose delete is pending or done: a comment write still queued for one is skipped, never reported. Ids are never reused; an id leaves the set only when its delete failed. */
    internal val deletedMarks: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    /** Shots being taken (marks and selections); a send waits for them and the pool never evicts a browser that has one. */
    internal val shotJobs: MutableSet<Job> = ConcurrentHashMap.newKeySet()
    internal val shotsInFlight: Boolean get() = shotJobs.any { it.isActive }

    /** The latest mark's visible box in page css px, kept fresh while its chip shows (scroll, resize); null = unknown or scrolled out, the chip hides. */
    internal var chipBox by mutableStateOf<Rect?>(null)
    internal var boxJob: Job? = null

    /** Answers to captureBoxes, intersectingMarks, hitMark, markBoxes and selectionBox still awaited, by request id. */
    internal val markWaiters = ConcurrentHashMap<String, CompletableDeferred<InspectorMessage>>()

    val selectionCount: Int get() = selection.count

    /** An open comment (hint of a fresh mark, input, card); the "Press Q" hint of an existing mark owns no keys, so it is not one. */
    val commentOpen: Boolean get() = chip != ChipState.Hidden && !existingHint

    internal val existingHint: Boolean get() = (chip as? ChipState.Hint)?.fresh == false

    /** Anything Esc could still end here, so the key is the app's and not the page's. */
    val active: Boolean get() = tool != WebTool.POINTER || gesture != null || !selection.isEmpty || marks.isNotEmpty()

    /** Enter, Q and the palette chip may open the comment input of the selection. */
    val commentReady: Boolean get() = tool == WebTool.SELECT && !selection.isEmpty && chip != ChipState.Input(null)

    internal fun escapeState(regionActive: Boolean, popoverOpen: Boolean, pickActive: Boolean) = EscapeState(
        regionActive = regionActive,
        popoverOpen = popoverOpen || commentOpen,
        gestureInProgress = gesture != null,
        pickActive = pickActive,
        selectionNonEmpty = !selection.isEmpty || marks.isNotEmpty(),
        tool = tool,
    )

    /** A page change drops everything bound to the old page, except the tool. */
    internal fun reset() {
        gesture = null
        drawing = PendingDrawing()
        afterglow = emptyList()
        selection = SelectionInfo.NONE
        marks = emptySet()
        chip = ChipState.Hidden
        commentText.edit { replace(0, length, "") }
        frames.drop()
        boxJob?.cancel()
        boxJob = null
    }

    /** The browser is closing: stops the box poll and cancels every page query still awaited. */
    internal fun dispose() {
        reset()
        shotJobs.forEach { it.cancel() }
        markWaiters.values.forEach { it.cancel() }
        markWaiters.clear()
    }
}
