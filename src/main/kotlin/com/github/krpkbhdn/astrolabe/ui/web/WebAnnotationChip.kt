package com.github.krpkbhdn.astrolabe.ui.web

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import java.awt.AWTEvent
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import com.github.krpkbhdn.astrolabe.ui.components.Label
import com.github.krpkbhdn.astrolabe.ui.components.card
import com.github.krpkbhdn.astrolabe.ui.theme.Radius
import com.github.krpkbhdn.astrolabe.ui.theme.Spacing
import com.github.krpkbhdn.astrolabe.ui.theme.Type
import com.github.krpkbhdn.astrolabe.ui.theme.colors
import com.github.krpkbhdn.astrolabe.ui.voice.LocalVoice
import com.github.krpkbhdn.astrolabe.ui.voice.VoiceTextArea

private val INPUT_WIDTH = 320.dp
private const val AUTOSAVE_MILLIS = 800L
private val CHIP_GAP = 6.dp

/**
 * The comment of the selected mark or of the page selection: a one-line hint that grows in place into a small input on the first typing
 * key. It sits next to the box it comments on ([ChipPlacement]: below it, else above, beside it, else on its visible part; clamped into
 * the canvas, clear of the palette at [paletteBounds]) and follows it on scroll and resize; it leaves the composition while that box is out of view. Mount it over the whole canvas.
 */
@Composable
internal fun WebAnnotationChip(view: WebView, state: WebState, viewport: PageViewport, paletteBounds: Rect?, modifier: Modifier = Modifier) {
    val a = view.annotations
    val chip = a.chip
    if (chip == ChipState.Hidden) return
    val density = LocalDensity.current.density
    val gap = with(LocalDensity.current) { CHIP_GAP.toPx() }
    BoxWithConstraints(modifier) {
        val canvas = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        // a chip whose box is off the canvas leaves the composition: an unlaid-out field must not keep focus or autosave
        val visible by remember(viewport, canvas) { derivedStateOf { a.chipBox?.let { ChipPlacement.visible(markRectPx(it, viewport, density), canvas) } == true } }
        if (chip !is ChipState.Hint) EndChipOnDispose(view, state, chip)
        if (visible) Box(
            Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val size = Size(placeable.width.toFloat(), placeable.height.toFloat())
                // read in the layout phase: a scroll moves the chip without recomposing anything
                val at = a.chipBox?.let { ChipPlacement.place(markRectPx(it, viewport, density), canvas, size, paletteBounds, gap) }
                layout(constraints.maxWidth, constraints.maxHeight) { if (at != null) placeable.place(IntOffset(at.x.toInt(), at.y.toInt())) }
            },
        ) {
            if (chip == ChipState.Input(null) || chip is ChipState.Card) SelectionPopover(view, state, chip) else ChipBody(view, state, chip)
        }
    }
}

/** Swallows every pointer event over the element, so a click on it never reaches the canvas below. */
internal fun Modifier.absorbPointer(): Modifier = pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }

/** The page selection's comment: the same card as ordinary element feedback; Ctrl+Enter or Save writes it, Esc or Cancel drops it and the selection. */
@Composable
private fun SelectionPopover(view: WebView, state: WebState, chip: ChipState) {
    val a = view.annotations
    val count = if (chip is ChipState.Card) view.pageItems.firstOrNull { it.id() == chip.itemId }?.targets()?.size ?: 1 else a.selectionCount
    Box(Modifier.absorbPointer()) {
        FeedbackCard(
            if (count == 1) "1 element" else "$count elements", false, a.commentText, if (chip is ChipState.Card) "Save" else "Add to review", !a.saving, emptyList(),
            { state.escapeChip(view) }, { state.submitChip(view) },
        )
    }
}

private fun markRectPx(box: com.github.krpkbhdn.astrolabe.ui.web.Rect, viewport: PageViewport, density: Float): Rect {
    val topLeft = viewport.toCanvas(Offset(box.x.toFloat(), box.y.toFloat())) * density
    return Rect(topLeft.x, topLeft.y, topLeft.x + (box.w * viewport.scale * density).toFloat(), topLeft.y + (box.h * viewport.scale * density).toFloat())
}

@Composable
private fun ChipBody(view: WebView, state: WebState, chip: ChipState) {
    // a Space held down while the hint had focus keeps counting from its key-down once the input exists
    var holdAt by remember { mutableStateOf<Long?>(null) }
    var spaceDown by remember { mutableStateOf(false) }
    // the key-up may land between the hint and the input, where no element sees it
    DisposableEffect(Unit) {
        val listener = AWTEventListener { if (it is java.awt.event.KeyEvent && it.id == java.awt.event.KeyEvent.KEY_RELEASED && it.keyCode == java.awt.event.KeyEvent.VK_SPACE) spaceDown = false }
        Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.KEY_EVENT_MASK)
        onDispose { Toolkit.getDefaultToolkit().removeAWTEventListener(listener) }
    }
    LaunchedEffect(chip is ChipState.Hint) { if (chip is ChipState.Hint) holdAt = null }
    val shape = RoundedCornerShape(Radius.md)   // the app's input radius: the compact hint and the field share it, never a pill
    Box(
        Modifier.card(shape, colors.surfaceRaised, raised = true).absorbPointer()
            // one even inset for the hint and the input (with its dictation row), so nothing touches the chip's edge
            .padding(if (chip is ChipState.Hint) PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm) else PaddingValues(Spacing.sm)),
    ) {
        if (chip is ChipState.Hint) Hint(view, state) { holdAt = it; spaceDown = true } else Input(view, state, holdAt) { spaceDown }
    }
}

@Composable
private fun Hint(view: WebView, state: WebState, onHold: (Long) -> Unit) {
    val hint = view.annotations.chip as? ChipState.Hint
    if (hint != null && !hint.fresh) {   // an existing mark: no focus and no key handling, so tool keys and Q reach the canvas
        val hasComment = view.pageItems.firstOrNull { it.id() == hint.itemId }?.comment()?.isNotBlank() == true
        Label(AnnotationCommentMode.existingHint(hasComment), Modifier.widthIn(max = INPUT_WIDTH), color = colors.textPrimary, style = Type.small, maxLines = 2)
        return
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val usable = LocalVoice.current?.dictationUsable == true
    Label(
        AnnotationCommentMode.hint(usable),
        Modifier.widthIn(max = INPUT_WIDTH)
            .onKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (it.key == Key.Escape) { state.escapeChip(view); return@onKeyEvent true }
                val delete = (it.key == Key.Delete || it.key == Key.Backspace) && !it.isShiftPressed && view.annotations.marks.isNotEmpty()
                when (AnnotationCommentMode.onKeyDown(it.utf16CodePoint, it.key == Key.Spacebar, it.isCtrlPressed || it.isAltPressed || it.isMetaPressed, delete)) {
                    CompactKey.IGNORE -> false
                    CompactKey.DELETE_MARKS -> { state.perform(view, WebAction.DeleteMarks); true }
                    // Space down may start a hold: the input counts the threshold from now
                    CompactKey.EXPAND -> { onHold(System.nanoTime()); state.chipTyped(view, ""); true }
                    CompactKey.EXPAND_AND_INSERT -> { state.chipTyped(view, String(Character.toChars(it.utf16CodePoint))); true }
                }
            }.focusRequester(focus).focusable(),
        color = colors.textPrimary, style = Type.small, maxLines = 2,   // wraps before it would cut the dictation part
    )
}

/** Leaving the screen with the input open commits it; a chip that is no longer this one (ended, or replaced by the next mark's) is left alone. */
@Composable
private fun EndChipOnDispose(view: WebView, state: WebState, chip: ChipState) {
    DisposableEffect(view, chip) { onDispose { if (view.annotations.chip == chip) state.endChip(view) } }
}

@Composable
private fun Input(view: WebView, state: WebState, holdAt: Long?, spaceStillDown: () -> Boolean) {
    val focus = remember { FocusRequester() }
    var hadFocus by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // typing is written to the item after a quiet moment; Enter, a new gesture or focus loss write at once
    LaunchedEffect(view) {
        snapshotFlow { view.annotations.commentText.text.toString() }.collectLatest {
            delay(AUTOSAVE_MILLIS)
            state.autoSaveChip(view)
        }
    }
    Box(
        Modifier.width(INPUT_WIDTH)
            .onFocusChanged { if (hadFocus && !it.hasFocus) state.endChip(view); hadFocus = it.hasFocus }
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    it.key == Key.Escape -> { state.escapeChip(view); true }
                    it.key == Key.Enter && !it.isShiftPressed -> { state.submitChip(view); true }
                    else -> false
                }
            },
    ) {
        VoiceTextArea(
            view.annotations.commentText, Modifier.width(INPUT_WIDTH),
            placeholder = if (view.annotations.chip == ChipState.Input(null)) "What should change here?" else "Comment",
            focusRequester = focus, minLines = 1, maxLines = 3, onSubmit = { state.submitChip(view) }, holdStartedAtNanos = holdAt, spaceStillDown = spaceStillDown,
        )
    }
}
